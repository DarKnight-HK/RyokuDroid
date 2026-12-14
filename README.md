# Strata

A home screen and lockscreen for Android built in layers: the wallpaper, the clock and the wallpaper's subject, which can rise in front of the time. Flutter draws the UI and Kotlin handles the system parts. It replaces the launcher, the lockscreen, the status bar and the notification shade.

## Themes

One tap in Settings → Theme changes the whole look. Your wallpaper, widgets and their positions stay as they are, and everything a theme sets stays editable afterwards.

| Theme | Look |
|---|---|
| **Strata** (default) | System sans, real app icons, glass clocks, nothing decorative |
| **Ryoku** | The ryoku desktop rice: monospace type, kanji marks, tinted icons, the seal and the unlock hint |
| **Mono** | Black and white: grey palette, monochrome icons, thin clocks |
| **Pop** | Chunky bubble digits in the wallpaper's accent, labelled dock |

## Screenshots

| Home | Lockscreen | Lock editor | App drawer | Control center |
|:-:|:-:|:-:|:-:|:-:|
| ![Home](docs/screenshots/home.jpg) | ![Lockscreen](docs/screenshots/lock.jpg) | ![Lock editor](docs/screenshots/editor.jpg) | ![App drawer](docs/screenshots/drawer.jpg) | ![Control center](docs/screenshots/control.jpg) |

The same launcher with three other wallpapers. The colors, the depth and the clock ink all follow the wallpaper:

| Mountain · home | Deer · lock | Earth · home | Earth · lock |
|:-:|:-:|:-:|:-:|
| ![](docs/screenshots/looks/mountain-home.jpg) | ![](docs/screenshots/looks/deer-lock.jpg) | ![](docs/screenshots/looks/earth-home.jpg) | ![](docs/screenshots/looks/earth-lock.jpg) |

The app list and carrier names are blurred.

## Features

### Look
- **Depth wallpaper.** The clock sits between the wallpaper and a cutout of its subject, like a mountain peak rising over the time. The cutout is made on the device with ML Kit, for any wallpaper. Each clock has three depth modes:
  - **Off:** the clock is always in front.
  - **Auto:** the clock goes behind the subject only while the time stays readable. The top of every digit and any date line underneath must stay clear.
  - **Always:** the clock is always behind the subject.
- **Ink that follows the wallpaper.** The app measures how bright the wallpaper is behind each item. Over a bright sky, the following switch to a dark ink of the same color, like a light status bar:
  - the clock and its date (the date is measured on its own)
  - the status rows
  - the unlock hint
  - widgets without a card

  Over a dark area they stay light.
- **Dynamic colors.** The palette comes from the wallpaper (Material You tonal scheme, the same as matugen). It can also be fixed to the ryoku palette or built from a custom seed color.
- **Wallpapers.** Use your own wallpapers or search wallhaven inside the app (SFW only). Crop and position each one with drag and pinch. The system wallpaper is kept in sync, so recents and app transitions match.
- **Clocks.** Nine styles:
  - inline
  - stacked
  - bubble (Pixel-like overlapping digits)
  - outline
  - analog
  - words
  - kanji
  - minimal
  - glass

  Each style has 12/24-hour time, several date formats or no date, and settings for color, size, tilt and glow.
- **Glass clock.** Tall, thin digits filled with a magnified copy of the wallpaper under a frost, with a lit rim and a soft shadow. They move with the parallax. Settings:
  - Glass or Solid
  - weight, from thin to bold
  - transparency

  The date sits above the time.
- **Rolling digits.** When the time changes, only the changed digits move. The old digit rises and blurs out while the new one rises into place. Unchanged digits stay still.
- **Parallax.** The wallpaper, the clock and the subject move at different depths as the phone tilts. Readings are taken 50 times a second and smoothed the same way at any frame rate.
- **Text size** is adjustable for the whole app.

### Home
- **Free widget placement.** Long-press the home screen to edit, then:
  - drag the clock or any widget to any spot
  - while dragging, it snaps to the centre and lines up with other widgets, with a guide line and a haptic tick
  - each frame wraps only what is drawn, so a small clock takes a small box
- **Resize from the frame.**
  - The corner knob, or a pinch, changes the size.
  - The side handles change the width and the bottom handle changes the height.
  - Width and height can drift apart only so far, so a widget keeps its shape. It stops with a tick at the limit and never grows wider than the screen.
  - Handles near the screen edge don't trigger the system back swipe.
- **Widgets.** Seal, clock, date, battery, custom text, next alarm, month calendar, and day and year progress. Each has a card or bare look, a color and a size.
- **Icons.** Settings → Home screen → Icons:
  - shape: the system's, circle, squircle, rounded or square (adaptive icons are cut from their own layers, older icons sit on a plate)
  - style: original, themed (each app's own one-colour glyph on a tonal plate, like Android 13), tinted or grey
  - size

  Long-press any app → Edit icon to rename it or give it a picture of your own.
- **Workspaces.** Up to six home pages, switched by swiping or from the page strip above the dock.
- **Edit mode** also lets you:
  - drag icons to reorder them or move them to another workspace
  - add or remove icons
- **App drawer.** Category tabs, frequent apps, an A–Z list with a scrubber, and search in thumb reach.
- **Hidden apps and vault.** Hidden apps stay out of the drawer and search. A gesture you choose opens them behind a PIN, password or pattern.
- **Double tap to lock.** Double-tap empty space on the home screen or the lockscreen to turn the screen off.

### Lockscreen
- **Live editor**, inspired by the iPhone's. Open it from home edit mode or from Settings → Lockscreen.
  - Drag, resize and stretch any widget, the clock included.
  - Tap a widget for its style. The clock sheet has live previews of every style.
  - **Preview** shows the real lockscreen. **Cancel** puts everything back.
- **Widgets behind the subject.** Widgets can go behind the wallpaper's subject like the clock. A widget the subject would hide completely stays in front.
- **Notifications.** Grouped per app on the lockscreen. Tap one to unlock and open it.
- **Fingerprint.** A fingerprint unlock dismisses the lockscreen at once, with no swipe.

### Everywhere
- **Strata status bar in every app** (accessibility service). It shows:
  - time and weekday
  - signal for each SIM, with the network type (4G/5G/H+/E)
  - VoLTE and VoWiFi
  - Wi-Fi and battery
  - airplane mode

  It stays clear of the camera punch hole, takes on each app's color and hides in fullscreen apps.
- **Control center.** Pulling down from the top in any app opens it instead of the stock shade. It follows the finger and closes with a flick or a swipe at the end of the list. It has:
  - SIM details
  - 19 tiles: Wi-Fi, mobile data, Bluetooth, airplane mode, torch, DND, auto-rotate, night light, hotspot, location, screen record, screenshot, battery saver, dark mode, sound, cast, song search, settings, and the system shade
  - brightness with an auto toggle
  - notifications with replies, actions and snooze

  Long-press a tile to reorder or hide tiles.

The app has six settings pages: look, clock, status bar, home, lockscreen and vault.

## Build

```
flutter build apk --release --split-per-abi --target-platform android-arm64
adb install -r build/app/outputs/flutter-apk/app-arm64-v8a-release.apk
```

On first launch Strata opens a setup page that asks for each permission in the app and says what it is for: home app, notifications, the status bar and control center (accessibility), the lock screen (display over other apps), signal and SIMs, and brightness and rotation. Each one turns on one part of Strata, and the page stays in Settings → Permissions & setup.

One permission can only be granted from a computer, and it is optional. It lets the night light tile switch night light directly; without it the tile opens the display settings:

```
adb shell pm grant dev.hex.ryoku_mobile android.permission.WRITE_SECURE_SETTINGS
```

## Fonts

- JetBrains Mono Nerd Font: the interface.
- Oswald: the glass clock. SIL Open Font License, see `assets/fonts/oswald-OFL.txt`.
