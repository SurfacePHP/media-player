package dev.surfacephp.plugins.mediaplayer;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import dev.surfacephp.app.SurfacePlugin;
import java.util.function.Consumer;
import org.json.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.*;
import androidx.media3.ui.PlayerView;

public final class MediaPlayer implements SurfacePlugin {
    static JSONObject result(Object value, String error) {
        try {
            return new JSONObject().put("ok", error == null)
                .put(error == null ? "value" : "error", error != null ? error : value == null ? JSONObject.NULL : value);
        } catch (JSONException impossible) { throw new AssertionError(impossible); }
    }

    private static Playback active;

    public static final class Playback extends MediaSessionService {
        MediaSession session;
        ExoPlayer player;

        @Override public void onCreate() {
            super.onCreate();
            player = new ExoPlayer.Builder(this).build();
            player.setAudioAttributes(AudioAttributes.DEFAULT, true);
            player.setHandleAudioBecomingNoisy(true);
            session = new MediaSession.Builder(this, player).build();
            active = this;
        }

        @Override public MediaSession onGetSession(MediaSession.ControllerInfo info) {
            return info.isTrusted() || info.getUid() == android.os.Process.myUid() ? session : null;
        }

        @Override public int onStartCommand(Intent intent, int flags, int id) {
            if (intent != null && "surface.play".equals(intent.getAction())) {
                player.setMediaItem(MediaItem.fromUri(intent.getData()));
                player.prepare();
                player.play();
                if (intent.getBooleanExtra("video", false)) {
                    startActivity(new Intent(this, Video.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
                return START_NOT_STICKY;
            }
            return super.onStartCommand(intent,flags,id);
        }

        @Override public void onDestroy() {
            active = null;
            session.release();
            player.release();
            super.onDestroy();
        }
    }

    public static final class Video extends Activity {
        PlayerView view;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            if (active == null) { finish(); return; }
            view = new PlayerView(this);
            view.setPlayer(active.player);
            setContentView(view);
        }
        @Override protected void onUserLeaveHint() {
            if (active != null && active.player.isPlaying() && getPackageManager()
                    .hasSystemFeature("android.software.picture_in_picture")) {
                try { enterPictureInPictureMode(new PictureInPictureParams.Builder().build()); }
                catch (IllegalStateException unavailable) { /* Background audio continues. */ }
            }
        }
        @Override protected void onDestroy() {
            if (view != null) view.setPlayer(null);
            super.onDestroy();
        }
    }

    public void call(Activity host, String op, JSONObject args, Consumer<JSONObject> done) {
        JSONObject response;
        try {
            Object value = true;
            if ("play".equals(op)) {
                Uri url = Uri.parse(args.getString("url"));
                if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                        || url.toString().length() > 4096) throw new IllegalArgumentException();
                host.startService(new Intent(host,Playback.class).setAction("surface.play")
                        .setData(url).putExtra("video",args.optBoolean("video")));
            } else if (active == null) {
                if (!"status".equals(op) && !"stop".equals(op)) throw new IllegalStateException();
                value = JSONObject.NULL;
            } else {
                ExoPlayer player = active.player;
                switch (op) {
                    case "pause": player.pause(); break;
                    case "resume": player.play(); break;
                    case "stop": player.stop(); player.clearMediaItems(); active.stopSelf(); break;
                    case "seek": player.seekTo(Math.max(0,args.getLong("milliseconds"))); break;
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
