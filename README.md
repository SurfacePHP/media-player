# MediaPlayer

Android Media3 streaming, background audio and picture-in-picture video. Private development package, `composer require surfacephp/media-player:dev-main`
after registering this repository as a Composer VCS source. Rebuild the native app.

```php
use Surface\MediaPlayer\MediaPlayer;

MediaPlayer::play('https://example.org/live.m3u8', video: true);
MediaPlayer::status();
```

Call play from the foreground using trusted URLs. Supports progressive HTTPS and HLS. The play request acknowledges scheduling, not successful decoding. status reports playing, milliseconds and failure. Audio continues through a media session service. Leaving the video screen with Home enters PiP on supported devices. Call stop to release playback.

Run `composer test` for the PHP bridge contract. Native behavior requires a device.
 Regenerate the manifest AAR with `python3 bin/manifest` after editing XML.
