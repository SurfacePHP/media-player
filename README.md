<p align="center">
  <a href="https://github.com/SurfacePHP/surface"><img src="docs/banner.svg" alt="SurfacePHP Media Player" width="100%"></a>
</p>

<p align="center"><strong>Streaming audio and video for SurfacePHP on mobile and desktop</strong></p>

<p align="center">
  <a href="https://packagist.org/packages/surfacephp/media-player"><img alt="Packagist downloads" src="https://img.shields.io/packagist/dt/surfacephp/media-player?style=flat-square&amp;logo=packagist"></a>
</p>

<p align="center"><a href="LICENSE">MIT</a> · <a href="https://opencollective.com/surfacephp">Sponsor SurfacePHP</a></p>

Android Media3, iOS AVPlayer and desktop libmpv streaming.

Install with `composer require surfacephp/media-player`. Rebuild the native app.

```php
use Surface\MediaPlayer\MediaPlayer;

MediaPlayer::play('https://example.org/live.m3u8', video: true);
MediaPlayer::status();
```

Call play from the foreground using trusted URLs. Supports progressive HTTPS and HLS. The play request acknowledges scheduling, not successful decoding. status reports playing, milliseconds and failure. Android uses a media session service. Leaving the video screen with Home enters PiP on supported devices. Call stop to release playback.

iOS uses AVKit for video presentation. For background playback and PiP set
`SURFACE_APPLE_BACKGROUND_AUDIO=1` with an SDK supporting that flag.

Desktop opens a separate video window and requires libmpv 2.x (client ABI).
Build with `cargo build --locked --release`. Copy the library from `target/release`
into your project's `.surface/plugins/` under `linux/libsurface_plugin_media_player.so`,
`windows/x64/surface_plugin_media_player.dll` or `macos/<arm64|x86_64>/libsurface_plugin_media_player.dylib`.
Install `libmpv.so.2` on Linux, `mpv-2.dll` next to the executable on Windows
or Homebrew mpv on macOS. Alternatively set `SURFACE_MPV_LIBRARY` to an absolute
trusted library path. Check redistribution terms for your mpv build.
Desktop does not implement mobile PiP. Call `stop()` before unloading the plugin.
`cargo test --locked` uses a generated tone, the null audio sink and no network.

Run `composer test` for the PHP bridge contract. Native behavior requires a device.
 Regenerate the manifest AAR with `python3 bin/manifest` after editing XML.
