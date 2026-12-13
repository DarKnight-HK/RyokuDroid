# Ryoku (Android)

A home screen and lockscreen for Android in the style of the ryoku desktop rice.

## Screenshots

| Home | Lockscreen | App drawer | Control center |
|:-:|:-:|:-:|:-:|
| ![Home](docs/screenshots/home.jpg) | ![Lockscreen](docs/screenshots/lock.jpg) | ![App drawer](docs/screenshots/drawer.jpg) | ![Control center](docs/screenshots/control.jpg) |

The app list and carrier names are blurred.

## Features

### Look
- **Depth wallpaper.** The clock sits between the wallpaper and a cutout of its subject. The cutout is made on the device with ML Kit, for any wallpaper. If the subject would cover the clock, the clock moves in front.
- **Dynamic colors.** The palette comes from the wallpaper (Material You tonal scheme, the same as matugen). It can also be fixed to the ryoku palette or built from a custom seed color.
- **Wallpapers.** Use your own wallpapers or search wallhaven inside the app (SFW only). Crop and position each one with drag and pinch. The system wallpaper is kept in sync, so recents and app transitions match.
- **Clocks.** Eight styles: inline, stacked, bubble (Pixel-like overlapping digits), outline, analog, words, kanji and minimal. Each style has 12/24-hour time, several date formats or no date, and settings for color, size, tilt, glow and depth.
- **Text size** is adjustable for the whole app.

### Home
- **Workspaces.** Up to six home pages, switched by swiping or from the bar above the dock.
- **Edit mode.** Long-press the home screen. Then:
  - drag icons to reorder them or move them to another workspace
  - add or remove icons
  - drag the clock, or tap it for its settings
- **App drawer.** Category tabs, frequent apps, an A–Z list with a scrubber, and search in thumb reach.
- **Hidden apps and vault.** Hidden apps stay out of the drawer and search. A gesture you choose opens them behind a PIN, password or pattern.
- **Double tap to lock.** Double-tap empty space on the home screen or the lockscreen to turn the screen off.

### Lockscreen
- **Live editor.** Open it from Settings → Lockscreen or from home edit mode.
  - Drag any widget, the clock included, to any spot. Pinch to resize the selected widget.
  - Tap a widget for its style: card or bare, color, and size.
- **Widgets.** Seal, clock, date, battery, custom text, next alarm, month calendar, day and year progress, and an unlock hint.
- **Widgets deep.** Puts the widgets behind the wallpaper's subject too.
- **Fingerprint.** A fingerprint unlock dismisses the lockscreen at once, with no swipe.

### Everywhere
- **Ryoku status bar in every app** (accessibility service). It shows:
  - time and weekday
  - signal for each SIM, with the network type (4G/5G/H+/E)
  - VoLTE and VoWiFi
  - Wi-Fi and battery

  It stays clear of the camera punch hole, takes on each app's color and hides in fullscreen apps.
- **Control center.** Pulling down from the top in any app opens it instead of the stock shade. It has:
  - SIM details
  - 19 tiles: Wi-Fi, mobile data, Bluetooth, airplane mode, torch, DND, auto-rotate, night light, hotspot, location, screen record, screenshot, battery saver, dark mode, sound, cast, song search, settings, and the system shade
  - brightness
  - notifications

  Long-press a tile to reorder or hide tiles.

The app has six settings pages: look, clock, status bar, home, lockscreen and vault.

## Build

```
flutter build apk --release --split-per-abi --target-platform android-arm64
adb install -r build/app/outputs/flutter-apk/app-arm64-v8a-release.apk
```

Then set Ryoku as the home app (Settings → Apps → Default apps → Home app).
The lockscreen needs "Display over other apps" permission. The settings page asks for it.

The status bar and control center in other apps need the accessibility service: Settings → Accessibility → Ryoku bar. For the signal type and the night light tile, grant two permissions over adb:

```
adb shell pm grant dev.hex.ryoku_mobile android.permission.READ_PHONE_STATE
adb shell pm grant dev.hex.ryoku_mobile android.permission.WRITE_SECURE_SETTINGS
```
