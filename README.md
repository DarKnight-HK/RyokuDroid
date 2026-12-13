# Ryoku (Android)

A home screen and lockscreen for Android in the style of the ryoku desktop rice.

## Screenshots

| Home | Lockscreen | App drawer | Control center |
|:-:|:-:|:-:|:-:|
| ![Home](docs/screenshots/home.jpg) | ![Lockscreen](docs/screenshots/lock.jpg) | ![App drawer](docs/screenshots/drawer.jpg) | ![Control center](docs/screenshots/control.jpg) |

The app list and carrier names are blurred.

## Features

- Depth wallpaper: the clock sits between the wallpaper and a cutout of its subject. The cutout is made on the device with ML Kit for any wallpaper. If the subject would cover the clock, the clock moves in front.
- Dynamic colors: the palette comes from the wallpaper (Material You tonal scheme, same as matugen). It can also be fixed to the ryoku palette or built from a custom seed color.
- Workspaces: up to six home pages, switched by swiping or from the bar above the dock. Long-press any app to send it to a workspace.
- App drawer: icon grid with labels, recent apps, A–Z scrubber, and search in thumb reach. Pull down to close.
- Hide apps, pin apps to the dock.
- Lockscreen: widgets in any order (seal, clock, date, battery, text, hint). Unlocks with the system keyguard, and a fingerprint unlock dismisses it right away.
- Full-screen layout: the system bars are hidden and the app draws its own status (time, network, battery).

Long-press an empty spot on the home screen to open the settings.

## Build

```
flutter build apk --release --split-per-abi --target-platform android-arm64
adb install -r build/app/outputs/flutter-apk/app-arm64-v8a-release.apk
```

Then set Ryoku as the home app (Settings → Apps → Default apps → Home app).
The lockscreen needs "Display over other apps" permission. The settings page asks for it.
