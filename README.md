# Phone Launcher

A home screen (launcher) for Android 13 and newer with a classic icon grid, a dock, folders, widgets, icon packs and an optional Claude assistant that can rearrange the home screen and clean up notifications. It is written in Kotlin and uses only what Android itself provides, without third-party libraries.

The launcher installs like any other app and stays off until you switch it on. One switch turns it on and off, and it switches itself off when it does not work.

## Install

1. On the phone, open the [latest release](https://github.com/Lukas0923xcv/Phone/releases/tag/latest) and download `phone-launcher.apk`.
2. Open the downloaded file. Android asks once whether your browser or file manager may install apps. Allow it and tap Install.
3. Open the app Phone Launcher. It shows one switch, and the switch is off.

Installing changes nothing on the phone. Your current home screen stays the home screen, and Android does not offer Phone Launcher as a home app at all while the switch is off.

## Switch it on

1. Open Phone Launcher and turn on "Use Phone Launcher as home screen".
2. Android asks which app should be the home app. Choose Phone Launcher and confirm with Set as default.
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
- Tap the Ask Claude bar above the dock to type a request, or touch and hold it to speak. It appears once Claude is set up, see below.

When another app asks to put a shortcut or a widget on the home screen (a browser's "Add to home screen", for example), Phone Launcher asks before it adds anything.

## Launcher settings

Touch and hold an empty spot of the home screen and choose Launcher settings.

| Section | Settings |
|---|---|
| Home screen | Columns (3 to 7), rows (4 to 9), apps in the dock (3 to 7), icon size, app names on or off, icon pack, icon colour |
| App list | Open the keyboard together with the list, hidden apps |
| Gestures | Swipe down for notifications, double tap to lock |
| Claude | API key, Claude bar on the home screen, sorting new apps into folders, list of Claude's changes with Undo |
| Notifications | Cleanup on or off, asking Claude about notifications no rule covers, rules, notifications removed in the last 24 hours, focus times |
| Backup of the arrangement | Save to a file, load from a file, bring back an earlier arrangement |

Icon colour draws every icon in shades of one colour: the wallpaper's main colour, or one you choose as #RRGGBB. Apps that ship a one-colour icon for Android 13's themed icons get that drawn on a plate of the colour; the others keep their shapes, with light and dark parts mapped onto the colour. Claude can switch it too.

Icon packs are separate apps. Phone Launcher reads packs in the `appfilter.xml` format that ADW Launcher and Nova Launcher established.

### Double tap to lock

Android lets an app switch the display off only through an accessibility service. The service of Phone Launcher does this one thing. It asks for no events and is not allowed to read window content (`app/src/main/res/xml/lock_service.xml`).

1. In the launcher settings, turn on "Double tap an empty spot to lock" and tap Accessibility settings.
2. Open Phone Launcher under Installed apps or Downloaded apps and switch it on.

From Android 13 on, Android blocks this setting for apps that were installed from a file and says "Restricted setting". After that message has appeared once, open App info for Phone Launcher, tap the three dots in the top right corner and choose Allow restricted settings. Then repeat step 2.

Android switches the service off when the app is force-stopped. It then has to be switched on again.

## Claude

Everything in this section is off until you switch it on, and nothing is sent anywhere before that.

### Set-up

1. Create an API key at console.anthropic.com (Settings > API keys). The account needs credit; Claude is paid per request from it.
2. In the launcher settings under Claude, tap API key and paste the key. It is encrypted with a key from Android's keystore and stored in the app's private storage. It is not part of any backup and is sent only to `api.anthropic.com`.
3. Turn on "Claude bar on the home screen".

### What the bar does

The conversation stays when you close the panel and starts fresh after ten minutes without use or with New chat. A request you send while Claude is still answering waits and goes out after the answer. A long press on the conversation copies it. Claude answers in the language you write in. Requests go to Claude Haiku 5.5. When Haiku judges a request too large, for example a complete reordering of all pages, it hands it to Claude Opus 5.5, and the panel says so. Every request carries a description of the home screen and the list of installed apps, so its size grows with the number of apps. The usage page of the Anthropic Console shows what the requests cost.

Claude can rearrange the home screen (pages, dock, folders, removing icons), open apps and settings pages, set timers and alarms, change the launcher settings, hide apps from the app list, find a wallpaper in your photos, and make notification rules and focus times. Every change first appears as a preview with Apply and Cancel. Opening an app or a settings page happens at once, since it changes nothing.

Each applied change is recorded with the arrangement and settings from before it. The panel offers Undo right after a change, and Launcher settings > Changes by Claude lists the last 20.

Widgets keep their place in any rearrangement. An icon the request does not mention keeps a place too; only icons Claude lists for removal leave the home screen. A new icon for which Claude names no cell goes to a free one: what the request does not mention stays in its cell and its dock slot as long as the page or the dock has room. Claude cannot uninstall apps, delete files or send messages: the app contains no function for any of it.

For a wallpaper, the launcher narrows your photos down on the phone (by date, album and upright format), puts up to 20 of them as small numbered previews on one picture and sends that one picture to Haiku, which picks a number. The chosen photo itself stays on the phone. Setting it takes a moment after Apply: the chat says so, and a short message says when it is in place or that it failed. This needs access to photos. Android asks for it after the first Apply, and the search then starts by itself. If you allow only selected photos (Android 14 and newer), Claude chooses among those. Photos without a date taken, such as pictures saved from a chat, are found by the date they were saved.

The picture button left of the text field opens Android's photo picker. It needs no access to your photos: the launcher gets only the picture you tap. Up to three pictures go with one message, and a tap on a preview above the field takes one off again. Each is scaled on the phone to at most 1568 pixels on its longest side and about 1.15 megapixels, the size Claude reads, and sent as a JPEG. In the chat a picture is called P1, P2 and so on. The newest three of a chat go along with every later request until New chat, so "make that the wallpaper" still works one message later. Claude can answer about a picture (a screenshot of a setting, a plant, a home screen you want to copy) and can propose one as the wallpaper, which then uses the picture at its full size.

"Put new apps into a fitting folder" sends the name of each newly installed app and the names of your folders to Haiku and places the app in the folder it picks, or on the first free spot.

### Notification cleanup

1. In the launcher settings under Notifications, turn on "Clean up notifications".
2. Android's page for notification access opens. Switch it on for Phone Launcher. On Android 13 and newer, Android may block it as a "Restricted setting" first; open App info for Phone Launcher, tap the three dots in the top right corner, choose Allow restricted settings and try again.

Rules are made by telling Claude in the bar, for example "remove all Temu offers" or "always keep messages from my mother". Keep rules win over remove rules. The rules are checked on the phone and cost nothing.

"Learn on the phone what I do not care about" (on by default with the cleanup) is a small word-counting filter that runs only on the phone. It learns from the notifications you swipe away and the ones you open, and once it has seen at least 10 of each it removes new ones it is at least 92 % sure you would swipe away. A bundle swiped away as a whole counts for each notification in it. A chat message its app takes back, because you read it, counts as opened. Clear all teaches nothing. Opening a wrongly removed one in the 24-hour list teaches it. No notification text leaves the phone this way.

Under the switch, the settings show whether Android has connected the cleanup and how many notifications it has seen, and how many of them were swiped away and opened, since the launcher started. If it says the cleanup is not connected although access is granted, switch the access for Phone Launcher off and on again in Android's settings.

With "Ask Claude about notifications no rule covers", a notification that matches no rule goes to Haiku with its app, title and text, and Haiku decides between remove and keep, keeping it when in doubt. At most 40 notifications an hour are sent, which bounds the cost.

Never removed, whatever a rule or Claude says: notifications that cannot be swiped away (calls, music, navigation, downloads), notifications with a login code, and notifications from banking and payment apps. Chat messages, calls, alarms, reminders and calendar events are removed only by a rule of yours, never by the filter or by Claude, and their text is not sent to Claude. Removed notifications stay listed for 24 hours under "Removed in the last 24 hours"; tapping one opens it.

A focus time hides chosen apps on the home screen and in the app list during set hours, and holds back their notifications until it ends. Inside a folder only the hidden apps go, and a folder with nothing left to show goes too. The cells stay theirs: an icon you drop on one lands next to it. Login codes come through all the same, since you are waiting for them.

## What happens to your data

Phone Launcher asks for these permissions:

| Permission | For |
|---|---|
| `QUERY_ALL_PACKAGES` | Listing the installed apps |
| `EXPAND_STATUS_BAR` | Opening the notifications on a swipe down |
| `INTERNET` | Claude, only when switched on |
| `READ_MEDIA_IMAGES` | Finding a wallpaper in your photos, asked for on first use |
| `READ_MEDIA_VISUAL_USER_SELECTED` | The same, when you allow only selected photos (Android 14 and newer) |
| `SET_WALLPAPER` | Setting the wallpaper Claude found |
| `SET_ALARM` | Timers and alarms through the clock app |

Notification access is not a permission in the manifest; you grant it in Android's settings. The build fails when the APK asks for anything not in this list (`ci/check-permissions.sh`).

What goes to Anthropic while Claude is on: the request you typed or spoke, a description of the home screen (app names, folders, positions, launcher settings, rules and focus times), the photo previews when you ask for a wallpaper, the pictures you attach, and the notifications described above. Anthropic's terms for API use apply.

The app contains no function that uninstalls apps or deletes files. The layout of your previous home screen belongs to that other app and is out of reach.

What the launcher stores is its own arrangement (`layout.json`) and its settings, both in its private app storage.

- Every save writes a new file and then swaps it in. The version before stays as `layout.json.bak`.
- A file that cannot be read is set aside and the backup is loaded. Nothing is overwritten with an empty home screen.
- When a save fails, for example because the phone's storage is full, the launcher says so and saves again when you leave the home screen.
- Before a change of the grid size or a loaded arrangement replaces the current one, the current arrangement is set aside. The newest five are kept, and "Bring back an earlier arrangement" restores one.
- "Save the arrangement to a file" writes a copy to a place you choose. The notification rules, focus times and Claude switches travel along in the same file, the API key does not.

The arrangement and the settings are open to Android's own backup of app data (`android:allowBackup`), so they are part of the phone's backup when that is switched on in Android's settings. What the safety net remembers about crashes, the API key and the list of removed notifications stay out of it (`app/src/main/res/xml/data_extraction_rules.xml`).

Uninstalling Phone Launcher deletes its own arrangement and settings, as with every app, and nothing else. Save the arrangement to a file first if you want it back later. After loading it on a fresh install, widgets need one tap each to be set up again.

## Updates

Download the newer `phone-launcher.apk` and install it over the old one. The arrangement and the settings stay, and Phone Launcher remains the home app.

This works because every release is signed with the same key and carries a higher version code (the number of commits).

## Build and signing

Every push to `main` runs the workflow `Build APK` (`.github/workflows/build.yml`). One job runs the unit tests and lint, builds the release APK, checks the permissions it asks for and verifies its signature. Four more jobs run the emulator tests described under Tests. When all of them have passed, about 25 minutes after the push, the last job publishes the APK as release `latest`.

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

`./gradlew testDebugUnitTest` runs 1500 unit tests without a phone. They cover the arrangement (placing icons, pages, a change of the grid size, applying an arrangement from Claude, taking over a whole arrangement for Undo and import), the file it is stored in (damaged and oversized files, the backup copy, a save that was interrupted), the rules of the safety net, the icon pack format, the search, the notification rules with the protection of codes and banking, the filter that learns on the phone, what counts as a swipe or a tap, the choice of photos for a wallpaper, and focus times with the question which apps they hide at a given minute.

They also cover the files behind the Claude features (rules, focus times, the list of removed notifications, the undo history), the reading of what Claude puts into a tool call, the arithmetic of the grid (which cell is under the finger, into a folder or next to it, where a page swipe ends), colours, and the texts of the app: every English text has a German one with the same blanks for numbers and names, and no text is left unused.

A third group covers what the cleanup decides for a new notification (focus time, rule, filter, Claude, in that order, with login codes passing a focus time), the question it sends to Claude and the hourly limit on such questions, the description of the phone that Claude reads, the chat surviving a rebuild of the home screen, the letter index and the search order of the app list, the shades an icon colour is drawn in, and how many cells a widget takes.

A fourth group covers the decisions that used to sit inside the screens: where a held icon lands and what letting go changes (a place, a folder, the remove bar, a full page, the cell of an icon a focus time hides), what an uninstall takes off the home screen, that no view is replaced under a resting finger, the order of the app list in German and English, when the Claude input field takes the keyboard back, that a removal is undone or made final exactly once, the weekdays of an alarm, and the queue that draws icons (every view that asks gets its icon once, and an icon drawn for an old icon size or an app updated meanwhile is drawn again).

A fifth group reads the files Android reads. The manifest asks for the permissions in the table above and no others, the home screen entry ships switched off, only the screens and services Android itself starts are open to other apps, the API key and the notification texts stay out of backups, and the markers the emulator test uses to make the launcher crash do nothing in a release build. The colours of the panels are checked in all four palettes (light and dark, fixed and taken from the wallpaper): each palette has every colour, and text has a contrast of at least 4.5 to 1 on its background. The build files are read the same way: the APK is published only after every other job has passed, the signing key reaches only the two steps that sign, the one action that does not come from GitHub is pinned to a commit, and the app ships with no library from outside.

The file you save the arrangement to has its own tests: what is written reads back as the same home screen with the same rules, focus times and switches, a file from an older version changes no switch it does not name, and a file that is cut off, far too large or damaged value by value is refused or read as a sound home screen.

Some of them try things at random, with fixed seeds so that a failure repeats. One makes up 3000 home screens and for each an answer from Claude that names items twice, names things that do not exist, asks for cells outside the grid and empties folders. Another does 48 000 steps by hand in random order (dropping, moving, folders, removing, a new grid size, pages). After every step the rules of the home screen are checked: no two items share a cell, nothing lies outside the grid, no item is in two places, a folder holds at least two apps, and nothing is gone that was not removed. A third damages 1500 arrangement files value by value and expects each to be read as a sound home screen or refused. The first of these found two faults in applying an arrangement from Claude, both fixed: a folder could be left with one app or none, and the last app of a folder could end up in two places. A fourth makes 300 home screens, changes each 40 times, undoes that and expects the home screen from before, cell by cell. A fifth takes one item off each of 1500 home screens (an icon, a widget, a whole folder, an app out of a folder) and expects Undo to bring back exactly what was there. It found that an app taken out of a folder came back at the end of the folder instead of its old place, which is fixed. A sixth looks at what an answer from Claude does to the icons it does not mention. Writing it showed four faults, all fixed: a new icon without a cell took the first cell of the page or the first dock slot and pushed the icon there away although other cells were free, an icon sent off a taken cell could do the same to the icon next to it, an icon that lost its cell could take the cell of its neighbour and send that one off in turn, and an icon lost its cell to a folder that went away again within the same answer.

Claude's tool calls are read like any text from outside. The tests for that found three faults, all fixed: an explicit `null` for an optional value (an album, a title) was taken as the word "null", a setting sent as a word instead of true or false switched the setting off, and `#-12345` passed as a colour.

The chat with Claude is tested against a stand-in (`FakeClaude`) that answers from a script and refuses a request the real API would refuse: reasoning from an earlier answer sent back under a different model, tool list or history. The HTTP client is tested against a small server on the same machine, with the status codes and bodies the API sends for a wrong key, missing credit, overload and a cut-off answer. No test talks to the real API, so none needs a key.

`ci/smoke_test.py` drives an Android emulator through `adb` and uses the app with taps, drags and the home button. It has 30 steps.

Nine are about the safety switch: installing changes nothing, the switch screen shows off, switching on with Keep and off again, the Switch back button, a single crash, two crashes, three starts that never reach the screen, a question nobody answers, and the Quick Settings tile in both directions.

The other nine are about the home screen: the app list with search and the home button, drag and drop between the app list, pages, a folder, the dock and the bar that removes icons, a widget with its menu and a new size, the grid size with a return to the earlier arrangement, hiding an app, a restart and an update over the installed app, double tap to lock, and two steps that record the arrangement before the safety steps and compare it at the end.

Twelve steps are about Claude and the notification cleanup:

- The API key is typed into the settings, is not shown while typed and does not lie in the app's storage in clear text. The bar appears on the home screen and covers no icon.
- A request, the proposal with its preview, Apply and Undo. Nothing changes before Apply, and the new icon moves none of the icons that were there.
- A request the larger model answers, followed by two more in the same chat. This is the sequence that ended in an error on a phone.
- Seven refusals of the API (wrong key, overload, no credit, a server error, a cut-off answer, a declined request, an invalid request), each with the text the panel shows for it, then a request that works and New chat.
- Typing, the delete key and Enter, also while Claude is still answering and without a tap on the field in between. Once on Android 16 an Enter sent while Claude was busy went nowhere, for reasons not found. Such an Enter is pressed once more and named in the summary, a second one in a run fails the step. Where Android tells the test where the keys of the on-screen keyboard are, it taps those too, delete included.
- A wallpaper from the photos: the launcher says it has no access, Apply brings Android's question, and after Allow the same request runs again by itself, finds the photo by its date and sets it. The panel has to stay open with the whole chat afterwards. It then reads the colour of the wallpaper from the screen.
- A picture from Android's photo picker: the test puts an orange picture of 2000 x 3000 pixels into the gallery, taps the picture button and, in the picker, the photo described with the picture's date. The stand-in for Claude checks that the picture arrives as a JPEG named P1, scaled to fit the size Claude reads with its shape kept, and proposes it as the wallpaper. After Apply the screen behind the icons has to be orange. The next request has to carry P1 again as a picture from earlier, while a picture chosen and taken off before sending must not go along.
- A rebuild of the home screen with the panel open. On a phone a new wallpaper changes the system colours and Android then builds every open screen anew, which once closed the panel and emptied the chat. The emulators do not rebuild for a wallpaper, so the test switches the dark theme, which forces the same rebuild, four times: with words typed and not sent, with a request still running, with a proposal nobody decided about, and with the Undo button showing. Each time the panel has to be open again as it was, the field has to take the delete key without a tap, the answer has to arrive once, Apply and Undo have to work on the new screen, and the launcher's process has to be the same one as before.
- A focus time made by chat: its app leaves the home screen and the app list on Apply and is back once the focus time is deleted. Before that, Claude sends settings of the wrong kind and an explicit `null`, and the launcher answers that nothing was given and shows no Apply button.
- Focus times and a folder: Claude puts two apps into a new folder, which moves nothing else. A focus time for one of them leaves the folder with the other app alone in it, a second focus time for that one takes the folder off the page, and the page then looks as it did before the folder. One step back ends the second focus time, two steps back in one answer end the first and take the folder away again.
- The cleanup: a notification that is swiped away is counted and teaches the filter, a login code that is swiped away teaches nothing, a rule made by chat removes what it names and leaves a login code alone, and with Claude asked an offer goes while a chat message and a login code are never sent to Claude.
- After a restart and an update of the app the key is still stored, Claude answers, Android has connected the cleanup again and the rule still holds.

These steps talk to `ci/fake_claude.py`, a stand-in for the Claude API that runs next to the emulator. It answers from a script and refuses what the real API refuses: a wrong key, a missing version header, an unknown model, parameters the current models reject, a tool call without its result, and reasoning sent back under another model, tool list or history. Every refusal fails the step. Only the debug build can be pointed at the stand-in. It reads the address from a file in its own storage and accepts nothing but plain HTTP to the machine it runs on. The release build has no such file and no exception for plain HTTP, so the steps are skipped there.

The emulator test is checked itself before it runs: `ci/smoke_selftest.py` tries its reading of the screen on made-up screens and its patience on a made-up phone that loses taps and swipes and takes its time, the way a busy emulator does. Two of the Claude steps also run there against a made-up launcher, once as it should be and once with each fault they are meant to catch (a folder that shows a hidden app, a folder that stays although all of it is hidden, a new icon that pushes another away, two steps back that undo only one), and each fault has to fail its step. The build job runs it together with the self-test of the stand-in.

A drag in the emulator test begins with a long press. In the runs of 08.12.2026 two such presses never became a drag, and the move after them was a swipe that opened the notifications or the app list. One cause lies in the launcher: when an app changes in the background, the launcher rebuilds its icons, and an icon that is replaced under a resting finger loses its long press. Whether that happened in those two runs is not proven, the emulator may also just have been late. Since then the launcher holds a rebuild back while a finger is on the screen or an icon is dragged, and catches up when the finger lifts (`RebuildGate`, with a randomized test of touches, drags and changes in any order). The test still checks what every drag did and repeats one that never started, holding longer. It does not repeat a drag that dropped the item in the wrong cell, it names every repeat in its summary, and more than three repeats in one run fail the run.

A notification is swiped away slowly, over 0.9 to 3.5 seconds. A quick swipe reaches a slow emulator as two or three points, the row has then moved too little to count, and it springs back. Slow swipes failed too, for a reason found later: in the run of 09.12.2026 for commit `0b49a48` the Android 14 emulator kept the notification through eight slow swipes that each ended at the edge of the screen, while Android 13 and 16 took it at the first. Android 14's own code explains it (`NotificationSwipeHelper` and `NotificationMenuRow`). A finger that moves slowly on a busy emulator lifts with no measurable speed, and a row let go without speed is thrown out only when the menu behind it has faded out completely. That menu fades in during a slow drag and fades out again only once the row has moved its whole width, and a finger that starts 12 % from one side and stops at the other edge never carries it that far. Six of the eight tries therefore carry the finger twice the width of the screen, past the edge. Two still end at the edge, in case an emulator drops a touch that leaves the screen. In the run for commit `d34f410` the first swipe was enough on Android 13, 14 and 16. The test leaves the shade alone for 2.5 seconds before each swipe, a measure from an earlier guess that costs little, and logs for every swipe that did nothing where the row lay afterwards and what Android's own log said meanwhile. The summary names every such swipe.

The app list step also measures three things: the pages, the dock and the app list keep clear of the status bar and the navigation bar, the open app list covers the home screen completely, and the status bar stays readable above it.

GitHub Actions runs the test on every push, on Google's emulator images (`google_apis`, x86_64, Pixel 6 profile): with the debug build on Android 13, 14 and 16, and with the release build on Android 14. That release build is signed in its job with a key that is created there and thrown away, and the key takes the same path through base64 as the real one. The screenshots and the device log of every job are attached to the workflow run as artifacts (`smoke-api33` to `smoke-api36` and `smoke-release`).

Results of 09.12.2026 for commit `a8cf91c` (workflow run 48268819308), published as version 1.0.77. Every later commit has its own run on the Actions page of the repository.

| Emulator | Build | Passed | Skipped | Failed |
|---|---|---|---|---|
| Android 13 (API 33) | debug | 30 | 0 | 0 |
| Android 14 (API 34) | debug | 30 | 0 | 0 |
| Android 16 (API 36) | debug | 30 | 0 | 0 |
| Android 14 (API 34) | release | 15 | 15 | 0 |

The 15 steps skipped with the release build are the twelve that need the stand-in for Claude, which only the debug build can be pointed at, and the single crash, the two crashes and the three failed starts, because only the debug build can be told to fail on purpose. No drag and no Enter key had to be repeated in this run, and on all three Android versions the first swipe took the notification away. The picture reached the stand-in for Claude at 875 x 1313 pixels on all three.

Not tested as of that date:

- A real phone. The emulators run Google's Android with Pixel Launcher as the previous home screen. Nothing OS brings its own home app and app switcher.
- Android 15.
- The real Claude API. Every test talks to the stand-in, so what the real models answer, how long they take and what a request costs are untested. The sorting of new apps into folders and voice input have no emulator step.
- A tap on a notification. The test posts notifications through Android's shell, and those report no tap. What a tap teaches the filter has unit tests only.
- The keyboard of a real phone. The emulators have Google's keyboard. The input field of the Claude panel misbehaved on a Nothing phone with its own keyboard, and the test cannot reproduce that.
- The German texts and the dark design on a screen. The emulators run in English and in the light design.
- Icon packs on a device. The reader for `appfilter.xml` has unit tests.
- Requests from other apps to add a shortcut or a widget.
- Saving the arrangement to a file and loading it through Android's file picker. The file format has unit tests.
- A work profile.
- An APK signed with the real key. The two secrets were not set yet, so no release existed.
