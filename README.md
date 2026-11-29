# Smooth Zoom Camera

Android camera prototype for the Moto G Stylus 5G (2024), with CameraX preview/capture, zoom controls, photo and video modes, and diagnostics.

## Project source

The current workspace source is being added to this repository. Open this project in Android Studio with Android SDK Platform 36 and JDK 17.

## Build

Use Android Studio to sync Gradle and run the `app` configuration on an Android device. Camera support depends on the phone exposing both rear lenses through a logical multi-camera configuration. The app disables capture unless it confirms both physical lens IDs during zoom verification.

Photos and videos are saved under `Pictures/SmoothZoom` and `Movies/SmoothZoom`. Tap **LOG** in the app to share camera diagnostics.
