# Night

An Android app for using the phone in the dark: a screen darker than the minimum brightness, a volume quieter
than the lowest step, and a torch with a brightness control. Everything works from Quick Settings tiles.

I made it for my own Pixel 8. It has no internet permission: it cannot send anything anywhere.

## Features

- **Night screen**: sets brightness to the minimum and draws a black overlay on top of it, also over the
  status bar. A slider sets how dark.
  - Turns itself off when the room gets bright (ambient light sensor, threshold in lux).
  - Turns itself off when you raise the brightness by hand.
  - Turns itself off after some hours with the display off.
- **Night volume**: lowers all audio by a set amount of dB, on top of the normal volume.
  Turns itself off after some hours with the display off.
- **Night torch**: the flashlight with brightness steps (on phones that support torch strength).
  Two options, off by default:
  - Press both volume keys together to turn it on or off.
  - While it is on, the volume keys change its brightness.
- **Auto brightness** tile: turns the system auto brightness on and off.
- Long-press a tile to open a slider for it.

## Install

There is no release APK. Build it with JDK 17 and the Android SDK:

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

`install.sh` does both, and `connect.sh` finds the phone over wireless adb (mDNS). Both have paths for my own
machine: change them first.

Then open the app and follow its steps:

1. Turn on the accessibility service. Night needs it to draw the overlay over the status bar and to keep the
   volume change active. It never reads what is on the screen. Android blocks this for sideloaded apps the first
   time: open the app info, tap ⋮ → "Allow restricted settings", and try again.
2. Allow "Modify system settings", so Night screen can set the brightness.
3. Add the tiles to Quick Settings (the app has buttons for this).

## License

MIT
