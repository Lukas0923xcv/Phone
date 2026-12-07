# Phone Launcher

A home screen (launcher) for Android 8.0 and newer with a classic icon grid, a dock, folders, widgets and icon packs. It is written in Kotlin and uses only what Android itself provides, without third-party libraries.

The launcher installs like any other app and stays off until you switch it on. One switch turns it on and off, and it switches itself off when it does not work.

## Install

1. On the phone, open the [latest release](https://github.com/Lukas0923xcv/Phone/releases/tag/latest) and download `phone-launcher.apk`.
2. Open the downloaded file. Android asks once whether your browser or file manager may install apps. Allow it and tap Install.
3. Open the app Phone Launcher. It shows one switch, and the switch is off.

Installing changes nothing on the phone. Your current home screen stays the home screen, and Android does not offer Phone Launcher as a home app at all while the switch is off.

On a Samsung phone, Auto Blocker can refuse the installation. If it does, turn it off under Settings > Security and privacy > Auto Blocker, install, and turn it on again. The same applies to every later update.

## Switch it on

1. Open Phone Launcher and turn on "Use Phone Launcher as home screen".
2. Android asks which app should be the home app. Choose Phone Launcher and confirm with Set as default. On Android 8 and 9, the page Default apps of Android's settings opens instead. Tap Home app there, choose Phone Launcher and go back. Android 8 remembers this choice: switched off and on again, Phone Launcher is the home screen at once, without the settings page.
3. The new home screen appears with the question "Keep Phone Launcher?". Tap Keep within 30 seconds. With Switch back, or without an answer, the previous home screen returns.

Switching on changes one Android setting: which app opens when you press the home button. Your apps, your files and the previous home screen with its layout stay as they are.

## Switch it off

Each of these brings the previous home screen back.

| Way | How |
|---|---|
| The switch | Open Phone Launcher in the app list, or touch and hold an empty spot of the home screen and choose "Switch launcher on or off". |
| Quick Settings tile | Pull the status bar down twice and tap the Phone Launcher tile. The switch screen has a button that adds the tile. While the launcher is off, the same tile opens the switch screen and starts switching on. |
| Android settings | Settings > Apps > Default apps > Home app. Choose the previous home screen. |
| Uninstall | Uninstall Phone Launcher like any app. Android goes back to the home screen it came with. |
| Safe mode | Open the power menu, then touch and hold Power off until Safe mode appears. In safe mode Android runs only the apps it came with, including its own home screen. |

The launcher also switches itself off without being asked:

- after two crashes within five minutes
- after three starts in a row that never reach the screen
- when nobody taps Keep within 30 seconds after switching on

The switch screen then says what happened and when, and shows the stack trace of the last crash.

A single crash does not switch the launcher off, but Android reacts to it by itself. It stops using a home app that has crashed without asking, and the next press of the home button shows its question "Select a Home app". Choose Phone Launcher and Always to carry on, or the previous home screen to go back. Until then the switch screen says that Android will ask, and when the crash happened.

Switching off is refused in one case: when the phone has no other home app to go back to.

### How the switch works

The entry that makes an app a home screen (`MAIN` with category `HOME`) sits on an activity alias, `.HomeAlias`, which ships disabled. Android only lists enabled entries, so a freshly installed Phone Launcher is not a home app. Switching on enables the alias and asks Android for the home role. Switching off disables the alias again, and Android falls back to the home app that is left. The code is in `app/src/main/kotlin/io/github/lukas0923xcv/phonelauncher/safety/`.

## Using the home screen

- Swipe up for the list of all apps. The field at the top searches it.
- Touch and hold an app in the list and drag it onto the home screen. Lifting the finger without dragging opens a menu with the app's shortcuts, Add to home screen, App info and Hide from app list.
- Touch and hold an icon on the home screen and drag it to move it. Held at the left or right edge, it moves to the next page, and past the last page a new one opens, up to 12 pages. Beyond 12, pages exist only while icons need the room: when every page is full and another app is added, or after a change to a smaller grid.
- Drop an icon on another icon to make a folder. Tap the folder to open it and tap its name to rename it. A folder with one app left turns back into that app.
- Drop an icon on the bar at the top to take it off the home screen. An Undo button stays for seven seconds. Removing an icon never uninstalls the app.
- Touch and hold an empty spot for Widgets, Wallpaper, Launcher settings and the switch.
- Touch and hold a widget to move it or to change its size.
- Swipe down for the notifications.
- Double tap an empty spot to switch the display off. This needs a one-time set-up, described below.

When another app asks to put a shortcut or a widget on the home screen (a browser's "Add to home screen", for example), Phone Launcher asks before it adds anything.

## Launcher settings

Touch and hold an empty spot of the home screen and choose Launcher settings.

| Section | Settings |
|---|---|
| Home screen | Columns (3 to 7), rows (4 to 9), apps in the dock (3 to 7), icon size, app names on or off, icon pack |
| App list | Open the keyboard together with the list, hidden apps |
| Gestures | Swipe down for notifications, double tap to lock |
| Backup of the arrangement | Save to a file, load from a file, bring back an earlier arrangement |

Icon packs are separate apps. Phone Launcher reads packs in the `appfilter.xml` format that ADW Launcher and Nova Launcher established.

### Double tap to lock

Android lets an app switch the display off only through an accessibility service, and only from Android 9 on. The service of Phone Launcher does this one thing. It asks for no events and is not allowed to read window content (`app/src/main/res/xml/lock_service.xml`).

1. In the launcher settings, turn on "Double tap an empty spot to lock" and tap Accessibility settings.
2. Open Phone Launcher under Installed apps or Downloaded apps and switch it on.

From Android 13 on, Android blocks this setting for apps that were installed from a file and says "Restricted setting". After that message has appeared once, open App info for Phone Launcher, tap the three dots in the top right corner and choose Allow restricted settings. On Samsung phones the entry can be on the App info page itself. Then repeat step 2.

Android switches the service off when the app is force-stopped. It then has to be switched on again.

## What happens to your data

Phone Launcher asks for two permissions: `QUERY_ALL_PACKAGES`, to list the installed apps, and `EXPAND_STATUS_BAR`, to open the notifications on a swipe down. It has no access to storage, contacts or the internet. The build fails when the APK asks for anything else (`ci/check-permissions.sh`).

The app contains no function that uninstalls apps or deletes files. The layout of your previous home screen belongs to that other app and is out of reach.

What the launcher stores is its own arrangement (`layout.json`) and its settings, both in its private app storage.

- Every save writes a new file and then swaps it in. The version before stays as `layout.json.bak`.
- A file that cannot be read is set aside and the backup is loaded. Nothing is overwritten with an empty home screen.
- When a save fails, for example because the phone's storage is full, the launcher says so and saves again when you leave the home screen.
- Before a change of the grid size or a loaded arrangement replaces the current one, the current arrangement is set aside. The newest five are kept, and "Bring back an earlier arrangement" restores one.
- "Save the arrangement to a file" writes a copy to a place you choose.

The arrangement and the settings are open to Android's own backup of app data (`android:allowBackup`), so they are part of the phone's backup when that is switched on in Android's settings. What the safety net remembers about crashes stays out of it (`app/src/main/res/xml/data_extraction_rules.xml`).

Uninstalling Phone Launcher deletes its own arrangement and settings, as with every app, and nothing else. Save the arrangement to a file first if you want it back later. After loading it on a fresh install, widgets need one tap each to be set up again.

## Updates

Download the newer `phone-launcher.apk` and install it over the old one. The arrangement and the settings stay, and Phone Launcher remains the home app.

This works because every release is signed with the same key and carries a higher version code (the number of commits).

## Build and signing

Every push to `main` runs the workflow `Build APK` (`.github/workflows/build.yml`). One job runs the unit tests and lint, builds the release APK, checks the permissions it asks for and verifies its signature. Six more jobs run the emulator tests described under Tests. When all of them have passed, about 25 minutes after the push, the last job publishes the APK as release `latest`.

When a job fails, nothing is published and the release stays what it was. A job that failed for a reason outside the app, an emulator that did not start for example, can be repeated on the page of the workflow run with Re-run failed jobs.

Signing needs two repository secrets, entered once under Settings > Secrets and variables > Actions > New repository secret.

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | The keystore file, base64-encoded in one line |
| `KEYSTORE_PASSWORD` | The password of the keystore and of its key `phonelauncher` |

Without the secrets the workflow still builds and tests, but publishes no APK. After entering them, start the workflow once by hand: Actions > Build APK > Run workflow.

Keep the keystore file and its password in a safe place outside this repository. An APK signed with another key does not install over the existing app. The app would have to be uninstalled first, which deletes the launcher's arrangement.

The certificate of the release key has this SHA-256 fingerprint:

```
94:C2:54:F6:5E:C5:F5:8B:18:9D:FE:83:3D:93:28:FB:F4:8A:11:59:29:C6:50:28:FE:21:1D:C4:B2:10:2A:14
```

`apksigner verify --print-certs phone-launcher.apk` shows the fingerprint of a downloaded APK.

A new key is created like this:

```
keytool -genkeypair -keystore release.jks -storetype PKCS12 -alias phonelauncher \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=Phone Launcher"
base64 -w0 release.jks
```

For a local build, install JDK 17 and the Android SDK with platform 36 and run `./gradlew assembleDebug`. The debug build has its own app id (`io.github.lukas0923xcv.phonelauncher.debug`) and installs next to the release build.

## Tests

`./gradlew testDebugUnitTest` runs 67 unit tests without a phone. They cover the arrangement (placing icons, pages, a change of the grid size), the file it is stored in (damaged and oversized files, the backup copy, a save that was interrupted), the rules of the safety net, the icon pack format and the search.

`ci/smoke_test.py` drives an Android emulator through `adb` and uses the app with taps, drags and the home button. It has 18 steps.

Nine are about the safety switch: installing changes nothing, the switch screen shows off, switching on with Keep and off again, the Switch back button, a single crash, two crashes, three starts that never reach the screen, a question nobody answers, and the Quick Settings tile in both directions.

The other nine are about the home screen: the app list with search and the home button, drag and drop between the app list, pages, a folder, the dock and the bar that removes icons, a widget with its menu and a new size, the grid size with a return to the earlier arrangement, hiding an app, a restart and an update over the installed app, double tap to lock, and two steps that record the arrangement before the safety steps and compare it at the end.

The app list step also measures three things: the pages, the dock and the app list keep clear of the status bar and the navigation bar, the open app list covers the home screen completely, and the status bar stays readable above it.

GitHub Actions runs the test on every push, on Google's emulator images (`google_apis`, x86_64, Pixel 6 profile): with the debug build on Android 8.0, 10, 13, 14 and 16, and with the release build on Android 14. That release build is signed in its job with a key that is created there and thrown away, and the key takes the same path through base64 as the real one. The screenshots and the device log of every job are attached to the workflow run as artifacts (`smoke-api26` to `smoke-api36` and `smoke-release`).

Results of 07.12.2026 for commit `6252e10` (workflow run 47814390200), before the two colour measurements were added. Every later commit has its own run on the Actions page of the repository.

| Emulator | Build | Passed | Skipped | Failed |
|---|---|---|---|---|
| Android 8.0 (API 26) | debug | 17 | 1 | 0 |
| Android 10 (API 29) | debug | 17 | 1 | 0 |
| Android 13 (API 33) | debug | 18 | 0 | 0 |
| Android 14 (API 34) | debug | 18 | 0 | 0 |
| Android 16 (API 36) | debug | 18 | 0 | 0 |
| Android 14 (API 34) | release | 15 | 3 | 0 |

The step skipped on Android 8.0 and 10 is double tap to lock. The test can send two taps quickly enough only from Android 11 on. On Android 8.0 there is nothing to test, because Android lets apps switch the display off only from version 9 on. The three steps skipped with the release build are the single crash, the two crashes and the three failed starts, because only the debug build can be told to fail on purpose.

Not tested as of that date:

- A real phone. The emulators run Google's Android with Pixel Launcher as the previous home screen. Samsung's One UI and Nothing OS bring their own home apps and settings pages.
- Android 9, 11, 12 and 15.
- The German texts and the dark design on a screen. The emulators run in English and in the light design.
- Icon packs on a device. The reader for `appfilter.xml` has unit tests.
- Requests from other apps to add a shortcut or a widget.
- Saving the arrangement to a file and loading it through Android's file picker. The file format has unit tests.
- A work profile.
- An APK signed with the real key. The two secrets were not set yet, so no release existed.
