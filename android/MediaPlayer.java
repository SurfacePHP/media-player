package dev.surfacephp.plugins.mediaplayer;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import dev.surfacephp.app.SurfacePlugin;
import java.net.URI;
import java.util.function.Consumer;
import org.json.*;
import androidx.media3.common.*;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.*;
import androidx.media3.ui.PlayerView;

public final class MediaPlayer implements SurfacePlugin {
    static JSONObject result(Object value, String error) {
        try {
            return new JSONObject().put("ok", error == null)
                .put(error == null ? "value" : "error", error != null ? error : value == null ? JSONObject.NULL : value);
        } catch (JSONException impossible) { throw new AssertionError(impossible); }
    }

    // All mutations run on Android's main thread. A queued start can arrive
    // after stop, a replacement, or even destruction of the calling Activity.
    private static Playback active;
    private static Start pending;
    private static long next;
    private boolean destroyed;

    private final class Start {
        final long id = ++next;
        final MediaPlayer owner = MediaPlayer.this;
        final Activity host;
        final Uri url;
        final boolean video;
        final Consumer<JSONObject> done;
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable timeout = () -> finish("playback_timeout");

        Start(Activity host, Uri url, boolean video, Consumer<JSONObject> done) {
            this.host = host;
            this.url = url;
            this.video = video;
            this.done = done;
        }

        void finish(String error) {
            if (pending != this) return;
            pending = null;
            main.removeCallbacks(timeout);
            done.accept(result(true, error));
        }
    }

    @Override public void onHostDestroyed() {
        destroyed = true;
        if (pending != null && pending.owner == this) pending.finish("cancelled");
        if (active != null && active.owner == this) active.shutdown();
    }

    public static final class Playback extends MediaSessionService {
        MediaSession session;
        ExoPlayer player;
        MediaPlayer owner;
        Video screen;

        private void initialize() {
            DefaultHttpDataSource.Factory network = new DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(false).setConnectTimeoutMs(12000).setReadTimeoutMs(12000);
            player = new ExoPlayer.Builder(this)
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(network))
                    .setWakeMode(C.WAKE_MODE_LOCAL).build();
            player.setAudioAttributes(AudioAttributes.DEFAULT, true);
            player.setHandleAudioBecomingNoisy(true);
            session = new MediaSession.Builder(this, player).build();
            addSession(session);
        }

        @Override public MediaSession onGetSession(MediaSession.ControllerInfo info) {
            return info.isTrusted() || info.getUid() == android.os.Process.myUid() ? session : null;
        }

        @Override public int onStartCommand(Intent intent, int flags, int id) {
            if (intent != null && "surface.play".equals(intent.getAction())) {
                Start start = pending;
                if (start == null || start.id != intent.getLongExtra("request", -1)) {
                    if (start == null && active == null) stopSelf(id);
                    return START_NOT_STICKY;
                }
                if (start.host.isDestroyed() || start.host.isFinishing()) {
                    start.finish("cancelled");
                    if (active == null) stopSelf(id);
                    return START_NOT_STICKY;
                }
                try {
                    if (player == null) initialize();
                    active = this;
                    owner = start.owner;
                    player.setMediaItem(MediaItem.fromUri(start.url));
                    player.prepare();
                    player.play();
                    if (start.video) {
                        start.host.startActivity(new Intent(start.host, Video.class)
                                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                    } else {
                        closeScreen();
                    }
                    start.finish(null);
                } catch (RuntimeException | LinkageError error) {
                    shutdown();
                    start.finish("playback_unavailable");
                }
                return START_NOT_STICKY;
            }
            return super.onStartCommand(intent,flags,id);
        }

        private void closeScreen() {
            if (screen == null) return;
            screen.view.setPlayer(null);
            screen.finish();
            screen = null;
        }

        private void release() {
            if (active == this) active = null;
            owner = null;
            closeScreen();
            if (session != null) {
                session.release();
                session = null;
            }
            if (player != null) {
                player.release();
                player = null;
            }
        }

        void shutdown() {
            release();
            stopSelf();
        }

        @Override public void onTaskRemoved(Intent rootIntent) {
            shutdown();
        }

        @Override public void onDestroy() {
            release();
            super.onDestroy();
        }
    }

    public static final class Video extends Activity {
        PlayerView view;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            if (active == null) { finish(); return; }
            view = new PlayerView(this);
            active.closeScreen();
            active.screen = this;
            view.setPlayer(active.player);
            setContentView(view);
        }
        @Override protected void onUserLeaveHint() {
            if (active != null && active.screen == this && !isFinishing() && active.player.isPlaying() && getPackageManager()
                    .hasSystemFeature("android.software.picture_in_picture")) {
                try { enterPictureInPictureMode(new PictureInPictureParams.Builder().build()); }
                catch (IllegalStateException unavailable) { /* Background audio continues. */ }
            }
        }
        @Override protected void onDestroy() {
            if (active != null && active.screen == this) active.screen = null;
            if (view != null) view.setPlayer(null);
            super.onDestroy();
        }
    }

    private void play(Activity host, JSONObject args, Consumer<JSONObject> done) {
        Object source = args.opt("url");
        if (!(source instanceof String) || ((String)source).length() > 4096 || !(args.opt("video") instanceof Boolean)) {
            done.accept(result(null, "invalid_media"));
            return;
        }
        URI url;
        try {
            url = URI.create((String)source);
            if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getRawUserInfo() != null
                    || url.getPort() == 0 || url.getPort() > 65535) throw new IllegalArgumentException();
        } catch (IllegalArgumentException bad) {
            done.accept(result(null, "invalid_media"));
            return;
        }
        if (pending != null) pending.finish("cancelled");
        Start start = new Start(host, Uri.parse(url.toASCIIString()), args.optBoolean("video"), done);
        pending = start;
        start.main.postDelayed(start.timeout, 12000);
        try {
            if (host.startService(new Intent(host, Playback.class).setAction("surface.play")
                    .putExtra("request", start.id)) == null) start.finish("playback_unavailable");
        } catch (RuntimeException failure) {
            start.finish("playback_unavailable");
        }
    }

    @Override public void call(Activity host, String op, JSONObject args, Consumer<JSONObject> done) {
        if (destroyed) { done.accept(result(null, "cancelled")); return; }
        if ("play".equals(op)) { play(host, args, done); return; }
        JSONObject response;
        try {
            Object value = true;
            if ("stop".equals(op)) {
                if (pending != null) pending.finish("cancelled");
                if (active != null) active.shutdown();
            } else if (active == null) {
                if (!"status".equals(op)) throw new IllegalStateException();
                value = JSONObject.NULL;
            } else {
                ExoPlayer player = active.player;
                switch (op) {
                    case "pause": player.pause(); break;
                    case "resume": player.play(); break;
                    case "seek":
                        Object ms = args.opt("milliseconds");
                        if (!(ms instanceof Long || ms instanceof Integer) || ((Number)ms).longValue() < 0) {
                            done.accept(result(null, "invalid_position"));
                            return;
                        }
                        player.seekTo(((Number)ms).longValue());
                        break;
                    case "status":
                        value = new JSONObject().put("playing",player.isPlaying())
                                .put("milliseconds",player.getCurrentPosition()).put("failed", player.getPlayerError()!=null);
                        break;
                    default: throw new IllegalArgumentException();
                }
            }
            response = result(value, null);
        } catch (Exception e) { response = result(null, "playback_unavailable"); }
        done.accept(response);
    }
}
