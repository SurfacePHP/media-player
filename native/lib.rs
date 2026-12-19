use libloading::Library;
use serde_json::{json, Value};
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::sync::Mutex;
use url::Url;

type Result<T> = std::result::Result<T, &'static str>;
type Handle = *mut c_void;
type Set = unsafe extern "C" fn(Handle, *const c_char, *const c_char) -> c_int;
type Get = unsafe extern "C" fn(Handle, *const c_char, c_int, *mut c_void) -> c_int;
type Command = unsafe extern "C" fn(Handle, *const *const c_char) -> c_int;

#[repr(C)]
struct Event {
    kind: c_int,
    error: c_int,
    userdata: u64,
    data: *const c_int,
}

struct Player {
    handle: Handle,
    command: Command,
    get: Get,
    wait: unsafe extern "C" fn(Handle, f64) -> *const Event,
    destroy: unsafe extern "C" fn(Handle),
    loaded: bool,
    failed: bool,
    _lib: Library,
}

// libmpv's client API permits calls from other threads. The mutex also
// serializes access to the event queue and prevents destruction during a call.
unsafe impl Send for Player {}
static PLAYER: Mutex<Option<Player>> = Mutex::new(None);

impl Drop for Player {
    fn drop(&mut self) {
        unsafe { (self.destroy)(self.handle) }
    }
}

fn library() -> Result<Library> {
    if let Some(path) = std::env::var_os("SURFACE_MPV_LIBRARY") {
        if !std::path::Path::new(&path).is_absolute() {
            return Err("absolute_library_path_required");
        }
        return unsafe { Library::new(path) }.map_err(|_| "missing_libmpv");
    }
    #[cfg(target_os = "macos")]
    let paths = [
        "/opt/homebrew/lib/libmpv.2.dylib",
        "/usr/local/lib/libmpv.2.dylib",
    ];
    #[cfg(target_os = "linux")]
    let paths = ["libmpv.so.2"];
    #[cfg(windows)]
    let paths = [std::env::current_exe()
        .map_err(|_| "missing_executable")?
        .with_file_name("mpv-2.dll")];
    paths
        .into_iter()
        .find_map(|p| unsafe { Library::new(p).ok() })
        .ok_or("missing_libmpv")
}

impl Player {
    fn new(video: bool, silent: bool) -> Result<Self> {
        let lib = library()?;
        unsafe {
            macro_rules! symbol {
                ($name:literal) => {
                    *lib.get(concat!("mpv_", $name, "\0").as_bytes())
                        .map_err(|_| "incompatible_libmpv")?
                };
            }
            let create: unsafe extern "C" fn() -> Handle = symbol!("create");
            let init: unsafe extern "C" fn(Handle) -> c_int = symbol!("initialize");
            let set: Set = symbol!("set_option_string");
            let command = symbol!("command");
            let get = symbol!("get_property");
            let wait = symbol!("wait_event");
            let destroy = symbol!("terminate_destroy");
            let handle = create();
            if handle.is_null() {
                return Err("player_unavailable");
            }
            let player = Self {
                handle,
                command,
                get,
                wait,
                destroy,
                loaded: false,
                failed: false,
                _lib: lib,
            };
            let option = |name: &CStr, value: &CStr| {
                if set(handle, name.as_ptr(), value.as_ptr()) < 0 {
                    Err("invalid_option")
                } else {
                    Ok(())
                }
            };
            option(c"config", c"no")?;
            option(c"load-scripts", c"no")?;
            option(c"ytdl", c"no")?;
            option(c"tls-verify", c"yes")?;
            option(c"idle", c"yes")?;
            if !video {
                option(c"vid", c"no")?;
            }
            if silent {
                option(c"ao", c"null")?;
            }
            if init(handle) < 0 {
                return Err("player_init_failed");
            }
            Ok(player)
        }
    }

    fn send(&self, args: &[&CStr]) -> Result<()> {
        let mut argv: Vec<_> = args.iter().map(|a| a.as_ptr()).collect();
        argv.push(std::ptr::null());
        if unsafe { (self.command)(self.handle, argv.as_ptr()) } < 0 {
            return Err("playback_error");
        }
        Ok(())
    }

    fn status(&mut self) -> Value {
        let mut paused: c_int = 0;
        let mut seconds: f64 = 0.0;
        unsafe {
            for _ in 0..256 {
                let event = &*(self.wait)(self.handle, 0.0);
                match event.kind {
                    0 => break,
                    7 => {
                        self.loaded = false;
                        // mpv_event_end_file's first field is the end reason.
                        self.failed = !event.data.is_null() && *event.data == 4;
                    }
                    8 => self.loaded = true,
                    _ => {}
                }
            }
            (self.get)(
                self.handle,
                c"pause".as_ptr(),
                3,
                (&mut paused as *mut c_int).cast(),
            );
            (self.get)(
                self.handle,
                c"time-pos".as_ptr(),
                5,
                (&mut seconds as *mut f64).cast(),
            );
        }
        json!({"playing":self.loaded && paused == 0,"milliseconds":(seconds * 1000.) as u64,"failed":self.failed})
    }
}

fn run(op: &str, args: &Value) -> Result<Value> {
    let mut state = PLAYER.lock().map_err(|_| "player_unavailable")?;
    match op {
        "play" => {
            let source = args["url"]
                .as_str()
                .filter(|s| s.len() <= 4096)
                .ok_or("invalid_media")?;
            let url = Url::parse(source).map_err(|_| "invalid_media")?;
            if url.scheme() != "https"
                || !url.username().is_empty()
                || url.password().is_some()
                || url.host().is_none()
            {
                return Err("invalid_media");
            }
            let path = CString::new(url.as_str()).map_err(|_| "invalid_media")?;
            let player = Player::new(args["video"].as_bool().ok_or("invalid_media")?, false)?;
            player.send(&[c"loadfile", &path])?;
            *state = Some(player);
        }
        "stop" => *state = None,
        "status" => return Ok(state.as_mut().map_or(Value::Null, Player::status)),
        _ => {
            let player = state.as_ref().ok_or("playback_unavailable")?;
            match op {
                "pause" => player.send(&[c"set", c"pause", c"yes"])?,
                "resume" => player.send(&[c"set", c"pause", c"no"])?,
                "seek" => {
                    let ms = args["milliseconds"].as_u64().ok_or("invalid_position")?;
                    let seconds = CString::new(format!("{}.{:03}", ms / 1000, ms % 1000)).unwrap();
                    player.send(&[c"seek", &seconds, c"absolute+exact"])?;
                }
                _ => return Err("invalid_operation"),
            }
        }
    }
    Ok(json!(true))
}

#[no_mangle]
pub extern "C" fn surface_plugin_abi_version() -> u32 {
    1
}
#[no_mangle]
pub extern "C" fn surface_plugin_id() -> *const c_char {
    c"media_player".as_ptr()
}

/// # Safety
/// Both arguments must be null or valid nul-terminated strings.
#[no_mangle]
pub unsafe extern "C" fn surface_plugin_call(
    op: *const c_char,
    data: *const c_char,
) -> *mut c_char {
    let answer = std::panic::catch_unwind(|| {
        if op.is_null() || data.is_null() {
            return Err("invalid_arguments");
        }
        let args = serde_json::from_slice(CStr::from_ptr(data).to_bytes())
            .map_err(|_| "invalid_payload")?;
        run(
            CStr::from_ptr(op)
                .to_str()
                .map_err(|_| "invalid_operation")?,
            &args,
        )
    });
    let response = match answer.unwrap_or(Err("player_unavailable")) {
        Ok(value) => json!({"ok":true,"value":value}),
        Err(error) => json!({"ok":false,"error":error}),
    };
    CString::new(response.to_string()).unwrap().into_raw()
}

/// # Safety
/// Only pass null or an unfreed result of surface_plugin_call.
#[no_mangle]
pub unsafe extern "C" fn surface_plugin_free(value: *mut c_char) {
    if !value.is_null() {
        drop(CString::from_raw(value));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn audio() {
        for url in [
            "file:///tmp/audio",
            "http://example.org",
            "https://user@example.org",
        ] {
            assert!(run("play", &json!({"url":url,"video":false})).is_err());
        }
        let player = Player::new(false, true).unwrap();
        player
            .send(&[c"loadfile", c"av://lavfi:sine=frequency=440:duration=10"])
            .unwrap();
        *PLAYER.lock().unwrap() = Some(player);
        let status = || run("status", &Value::Null).unwrap();
        for _ in 0..200 {
            if status()["playing"] == true {
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(10));
        }
        assert_eq!(status()["playing"], true);
        run("pause", &Value::Null).unwrap();
        assert_eq!(status()["playing"], false);
        run("seek", &json!({"milliseconds":1000})).unwrap();
        run("resume", &Value::Null).unwrap();
        run("stop", &Value::Null).unwrap();
        assert_eq!(status(), Value::Null);
    }
}
