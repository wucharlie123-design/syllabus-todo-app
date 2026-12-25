# Vector launcher icon

The approved camera, rear flyer, and bell composition has been redrawn as flat vector paths. Palette: navy #102B52, coral #FF6252, ivory #FFF6E8. The SVG master is in `branding/snaplan-icon-vector-master.svg`; the packaged launcher uses Android VectorDrawable XML and AdaptiveIconDrawable, without an embedded bitmap.

Adaptive foreground is scaled to 0.54 around its center to keep the whole illustration inside circular launcher masks. A legacy vector fallback is also included. Small icons still render onto device pixels, but no longer enlarge a fixed-resolution source or retain raster texture.

QA-only rendering probe:

```sh
./gradlew -PqaApp -PiconUiTest assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.group7.eventtodo.qa.test/com.group7.eventtodo.IconDeviceProbe
```

The probe checks the native drawable types and renders 48, 320, and 768 pixel previews on the device. It does not change planner records. Version 0.8.2-vector-icon was installed only to the QA package on Galaxy A51; production installation remains unchanged.
