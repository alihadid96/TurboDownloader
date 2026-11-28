# Turbo Downloader – Video & MP3 Downloader (Android)

Native Android app (Kotlin + Jetpack Compose, Material 3) with an IDM-style download manager.

## Features
- **Smart URL detection** – Paste button, Android Share menu ("Download with Turbo"), "Open with" for media links, optional clipboard detection (asks for consent first).
- **Analysis** – thumbnail, title, duration, size and type for direct media files, HLS (.m3u8) streams and web pages that openly publish their media (Open Graph, `<video>`/`<source>`, schema.org, direct links).
- **Resolutions** – 1080p / 720p / 480p / 144p (plus 360p/240p when offered); unavailable ones are shown disabled, with estimated sizes.
- **MP3** – 320 / 192 / 128 kbps, using the device's decoders and the bundled LAME encoder; ID3 title/artist + cover art; saved to `Music/TurboDownloader`.
- **Download manager** – multi-connection segmented downloads, queue, max simultaneous downloads, pause/resume (when the server supports ranges), cancel, retry, speed + ETA, global speed limiter, foreground-service background downloading with progress notification, recovery after restart, network-loss handling, Wi-Fi-only mode, storage check, duplicate detection.
- **Separate audio/video streams** are merged (no re-encoding); MPEG-TS streams are remuxed to MP4.
- **Library** – Videos / Music / Documents / Other files, search, sort, play (Media3 player), share, rename, delete.
- **In-app browser** – address bar, back/forward/refresh, send page to downloader, passive detection of media the page loads, and site-offered file downloads. No script injection.
- **Settings** – default resolution, default MP3 quality, max simultaneous downloads, connections per download, speed limit, download folder (default or any folder you pick), Wi-Fi only, dark/light/system theme, notifications, clipboard detection, clear history.

### What it won't do
YouTube, DRM streaming services, music services and social networks whose terms don't permit third-party downloading show a "downloading not permitted" message. Encrypted (AES/SAMPLE-AES/DRM) and live HLS streams are refused. DASH (.mpd) isn't supported. The list of restricted services is in `provider/RestrictedProviders.kt`.

## Building the APK (GitHub Actions – no PC setup needed)
1. Create a **public** GitHub repository (e.g. `TurboDownloader`) and upload the contents of this folder to it (keep the `.github` folder).
2. GitHub runs **Actions → Build APK** automatically on every push to `main`.
3. When it finishes (~8–12 min), open the repository's **Releases** page: the newest release contains
   - `TurboDownloader-1.0.0-release.apk` – signed release build (install this one)
   - `TurboDownloader-1.0.0-debug.apk` – debug build
4. On the phone: download the release APK, open it, allow "Install unknown apps" for your browser/file manager when asked.

### Keeping the same signing key (recommended)
Without secrets the workflow creates a new key on each build, so a newer build can't install over an older one (uninstall first). To sign every build with your own key, create one once:
```
keytool -genkeypair -v -keystore turbo.jks -alias turbo -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 turbo.jks > turbo.jks.b64
```
and add these repository secrets (Settings → Secrets and variables → Actions): `KEYSTORE_BASE64` (content of turbo.jks.b64), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`turbo`), `KEY_PASSWORD`. Keep `turbo.jks` safe and never commit it.

## Building locally
Android Studio Ladybug or newer, JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1.
```
./gradlew assembleDebug        # app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # parser / download-plan unit tests
```

## Project layout
```
app/src/main/java/com/turbodownloader/app/
  provider/   MediaProvider interface, ProviderRegistry, WebMediaProvider (direct/HLS/page), HlsParser,
              PageScanner, RestrictedProviders  ← add new authorized providers here
  download/   DownloadEngine (queue/concurrency/network), DirectDownloader (segmented, resumable),
              HlsDownloader, SpeedLimiter, StorageManager (MediaStore/SAF), DownloadService, Notifications
  convert/    Mp3Converter (MediaCodec → LAME), LameEncoder (JNI), Id3Writer, StreamMuxer (merge/remux)
  data/       Room database (download history), DataStore settings
  ui/         Compose screens: home, browser, downloads, library, settings, player
app/src/main/cpp/  LAME 3.99.5 encoder sources (LGPL) + JNI bridge
```

## Storage locations
- Android 10+: `Movies/TurboDownloader`, `Music/TurboDownloader`, `Download/TurboDownloader` (via MediaStore, no storage permission needed).
- Android 8–9: same folders; the app asks for storage permission on the first download.
- Or any folder you choose in Settings → Download location.

## Licenses
App code: yours. LAME MP3 encoder: LGPL-2.0 (`app/src/main/cpp/lame/LICENSE-LGPL.txt`), linked as a shared library (`libturbomp3.so`).
