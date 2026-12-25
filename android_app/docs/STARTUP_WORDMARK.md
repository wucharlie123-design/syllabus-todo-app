# SnaPlan name during the system launch window

QA preview version 0.9.4-startup-wordmark, code 25.

The system-managed splash was previously camera-only, while the following app-owned loading screen contained the SnaPlan title and progress bar. The initial drawable now combines the camera and navy SnaPlan wordmark, so a cold launch identifies the app before its first Activity frame. Both API 31+ splash configuration and the older starting-window resource use this asset. The central artwork stays within the 192/288 circular safe area; the launcher icon is unchanged. No extra startup delay is added.

The wordmark is generated vector glyph geometry from the device's Roboto font at weight 700. Font copyright and Apache 2.0 license notices are bundled under res/raw; no font binary is packaged. This is a static wordmark in the system window; the subsequent app loading UI retains native text, a brief camera gesture and the real initialization indicator.

Validation adds raster checks for title pixels and the circular safe area to the existing startup suite, plus a physical cold-launch screenshot on Galaxy A51 / Android 13. Resource compatibility for older Android is compile-checked rather than a separate physical device test.

Reference: [Android splash icon dimensions](https://developer.android.com/develop/ui/views/launch/splash-screen/).

This local QA preview does not replace the existing public GitHub APK.
