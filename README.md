<p align="center">
  <a href="https://github.com/SurfacePHP/surface"><img src="docs/banner.svg" alt="SurfacePHP Media Player" width="100%"></a>
</p>

<p align="center"><strong>Streaming audio and video for SurfacePHP on mobile and desktop</strong></p>

<p align="center"><a href="LICENSE">MIT</a> · <a href="https://opencollective.com/surfacephp">Sponsor SurfacePHP</a></p>

Android Media3, iOS AVPlayer and desktop libmpv streaming.

With the local catalog configured, run `surface plugin add media-player` in the
project and rebuild the native app. Use a custom build; Surface Go omits this package.

```php
use Surface\MediaPlayer\MediaPlayer;

MediaPlayer::play($trustedHttpsUrl, video: true)->then($onScheduled, $onError);
// In a later event or timer:
MediaPlayer::status()->then(static function (?array $state) use ($render): void {
    $render($state); // null when stopped
}, $onError);
// Controls are separate user actions:
MediaPlayer::pause();
MediaPlayer::seek(3400); // milliseconds
MediaPlayer::resume();
MediaPlayer::stop();
```

Call `play()` from the foreground using trusted URLs. Supports progressive HTTPS
and HLS. The play request acknowledges scheduling; check `status()` for decoding
errors and the current position. Android uses a Media3 session service. On
supported devices, pressing Home during video playback enters PiP. Use `stop()`
to release the session and dismiss the video screen. Closing the host task also
releases the session. A pending start resolves with `cancelled` after replacement,
stop, or host destruction. Android service startup has a 12-second deadline.

iOS uses AVKit for video presentation. For background playback and PiP set
`SURFACE_APPLE_BACKGROUND_AUDIO=1` with an SDK supporting that flag.
Rebuild iOS clients to reject unavailable video presentation with
`no_presenter`. An existing audio stream keeps playing if the new video
screen cannot open. A rejected first start releases its playback session.
Going into the background keeps the session for audio and PiP; `stop()` or
app termination releases the player, the current item and the video screen.

Desktop opens a separate video window and requires libmpv 2.x (client ABI).
Build with `cargo build --locked --release`. Copy the library from `target/release`
into your project's `.surface/plugins/` under `linux/libsurface_plugin_media_player.so`,
`windows/x64/surface_plugin_media_player.dll` or `macos/<arm64|x86_64>/libsurface_plugin_media_player.dylib`.
Install `libmpv.so.2` on Linux, `mpv-2.dll` next to the executable on Windows
or Homebrew mpv on macOS. Alternatively set `SURFACE_MPV_LIBRARY` to an absolute
trusted library path. Check redistribution terms for your mpv build.
Desktop does not implement mobile PiP. Call `stop()` to release the window
and stream; the desktop host also releases the current player on shutdown.
`cargo test --locked` uses digital silence, the null sink and no network.

For an internal HTTPS origin, set `SURFACE_MEDIA_PLAYER_CA_FILE` to the
absolute path of one public PEM CA certificate when building the desktop app.
The SDK stores the public certificate with this plugin only. It is supplied to
libmpv for the player's lifetime. Hostname and certificate checks stay enabled.
Use current libmpv and FFmpeg builds with TLS verification; for HLS use trusted
playlists with HTTPS segments and keys. Never supply arbitrary user playlists.

### Errors and migration

Version 1 keeps the PHP methods and rejects port zero, backslashes, credentials,
non-HTTPS sources and negative positions. Handle `InvalidArgumentException`
before dispatch and `NativePluginException` for missing or incompatible
libraries and unavailable controls. After scheduling, inspect `failed` and
`playing` independently. A paused or completed stream can have both flags false.
The desktop network timeout is 12 seconds per I/O; seek support depends on the
stream and server. A new `play()` replaces the current stream.

Run `composer test` for the PHP bridge contract. On each host use a trusted
progressive MP4 and an HLS VOD: wait for position to advance, pause, seek,
resume, stop twice and verify a null status. Retry after a missing or damaged
file. Check PiP on a supported mobile device.
Regenerate the manifest AAR with `php bin/manifest` after editing XML.
