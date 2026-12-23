# Runner

A personal Android app for tracking runs, in place of Strava.

- Records runs with GPS, also while the screen is off, and draws them on a map
- Keeps a history with pace, splits, climb and weekly totals
- Suggests loops of a chosen length from where you are, with ground you haven't run before first
- Shows your Hevy workouts with weekly volume (needs a Hevy Pro API key)
- Shows steps, and meals from MyFitnessPal, through Android's Health Connect
- Imports GPX and TCX files, such as the ones Huawei Health exports

Runs are stored on the phone, and in its Android backup if that is on. Asking for routes sends your current position to
[openrouteservice](https://openrouteservice.org), which needs a free key from a
[HeiGIT account](https://account.heigit.org/signup). Both keys go in the app's Settings, never in this repository.

## Building

```
./gradlew :core:test :app:assembleDebug
```

This needs JDK 17 and the Android SDK. Each push also builds the app on GitHub, as `runner-apk` on the workflow run.

- `core` has the logic (tracks, splits, file import, route suggestions) and runs without Android
- `app` has the screens and the recording service

`app/debug.keystore` is a test signing key that is checked in on purpose, so each build installs over the last one and
keeps your runs. Anyone can sign with it, so only install builds you got from this repository.
