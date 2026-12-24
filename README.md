# ScootKite

> [!WARNING]
> **Project discontinued**
>
> Ather changed the API this app used for login. New sign-ins no longer work. The login screen is still in the app.
>
> **Bluetooth still works without login.** Choose **Connect via Bluetooth** on the welcome screen to pair your scooter.
>
> v1.7.1 is the final release. This project is no longer maintained. Thank you to everyone who used the app, reported issues and supported its development.

ScootKite was previously called AtherMate. It runs on Android 8.0 and later.

[Download ScootKite v1.7.1](https://github.com/PaswanRaunak/ScootKite/releases/download/v1.7.1/ScootKite-v1.7.1-release.apk) · [Release notes](https://github.com/PaswanRaunak/ScootKite/releases/tag/v1.7.1)

Install the APK over your existing AtherMate installation to keep your settings.

**ScootKite is an independent app. It is not affiliated with, endorsed by, or sponsored by Ather Energy Limited.**

Ather and its model names identify compatible vehicles. All trademarks belong to their respective owners.

## Screenshots

<p align="center">
  <img src="docs/screenshots/welcome.png" width="31%" alt="Welcome screen with Bluetooth and phone sign-in options">
  <img src="docs/screenshots/dashboard-light.png" width="31%" alt="Light dashboard showing battery level and estimated range">
  <img src="docs/screenshots/dashboard-dark.png" width="31%" alt="Dark dashboard showing battery level and estimated range">
</p>

The dashboard screenshots use sample ride data.

If an older version cannot check for updates after the repository rename, download the APK above and install it over the existing app.

## Getting started

Pair while parked. See the [Bluetooth setup guide](docs/BLUETOOTH-SETUP.md) for Android permissions and checks on the scooter. Calls, music, notifications and handlebar controls depend on your phone and dashboard firmware. Bluetooth pairing does not grant access to cloud data.

The default [scooter illustration](docs/PRODUCT-IMAGES.md) follows the app’s light and dark themes. Choose a colour in **Settings → Artwork** for a model-specific drawing.

## Project credits and source status

- [@karmugilen’s Athr+](https://github.com/karmugilen/athr-plus) supplied the v1.1.x foundation, including the Kotlin and Compose architecture, navigation, sign-in and cloud client, scooter monitoring, charge limiter, battery history, theming, original artwork and widget, Rust calculations, maps, update system, build setup and documentation.
- [@PaswanRaunak’s AtherMate](https://github.com/PaswanRaunak/ScootKite) added the Bluetooth dashboard link and Quick Settings tile, charging history and widget, ride insights, range learning, UI redesign, app icon and subsequent releases.

This repository has no project-wide license. Third-party components remain subject to their own licenses.

## Build and test

Requires JDK 17 or 21, Android SDK API 35, Build-Tools `35.0.0`, NDK `26.1.10909125`, and Rust with these targets:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
```

Configure `android/local.properties` with your SDK path (`sdk.dir=/path/to/Android/Sdk`), or set `ANDROID_HOME`. Local properties and generated build files are ignored by Git.

The native build uses Bash. On Windows install Git for Windows, or set `ATHER_BASH` to your Bash executable.

```powershell
.\android\gradlew.bat -p android :app:assembleDebug :app:testDebugUnitTest
```

```sh
sh android/gradlew -p android :app:assembleDebug :app:testDebugUnitTest
```

Find the test APK at `android/app/build/outputs/apk/debug/app-debug.apk`. The package ID remains `io.ather.pro`. In-place updates require the same signing key and a compatible version code. See [app updates](docs/APP-UPDATES.md) for release signing and verification.

## Features that depend on account access

These features require an existing session or previously saved data. They are unavailable to new users connecting only over Bluetooth.

- **Battery and range** show the most recent values supplied by the vehicle service. A cached reading can be older than the last refresh.
- **Charge limits** use the measured level and an estimated stop time. Stopping depends on Android background execution, connectivity and the scooter accepting the command.
- **Charging history** stores measured battery readings and estimated energy costs using the tariff at the end of each session.
- **Ride insights** use stored trips to estimate range and compare weekly and monthly riding costs.
- **Home-screen widgets** show saved charge and range data, with timestamps for the last sync.

## Privacy and credentials

Session data stays in local app storage. The app uses Android Keystore-backed encrypted preferences where available, with a private preferences fallback if encrypted storage cannot be initialized. GitHub update requests do not use scooter credentials.

Grant only the permissions needed for your chosen Bluetooth features. Caller names and message previews may be visible to anyone who can see the dash. Keep account tokens, phone numbers, local properties, signing keys and private logs out of commits, issue reports and screenshots.
