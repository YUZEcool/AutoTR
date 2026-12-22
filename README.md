# AutoTR

An Android automation helper for **Touken Ranbu Online (Japanese server)**.

AutoTR drives the game through a virtual display, so the game keeps running while the
app stays in the background, and provides a full-screen blackout overlay for unattended
farming sessions.

> Status: early development (`v0.141`). Built and tested on real devices, not on emulators.

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/configuration-management.jpg" width="600" alt="Configuration management">
  <img src="docs/screenshots/blackout-overlay.jpg" width="220" alt="Blackout overlay">
</p>

Left: configuration management — create, rename, duplicate and delete profiles while the
other entry points stay locked. Right: the blackout overlay used during screen-off farming.

## Features

**Task pipeline**
- Task pages: launch / sortie / limited events / drills / expeditions / rewards / live status / inventory
- Each page can be enabled, disabled and reordered per configuration
- Configurations are fully independent: every setting, page set and page order is stored per profile
- Hot save: changes are written back immediately, there is no "Save" button

**Editing modes**
- *Edit configuration*: create, rename, duplicate and delete profiles
- *Edit task*: drag-and-drop task page ordering, counter shown while editing
- While editing, other tabs are dimmed and silently ignore taps, so the edit session
  must be finished before anything else can be touched

**Blackout overlay (screen-off farming)**
- Full-screen black Activity, system bars hidden in immersive mode
- Shows a large clock, battery level, current step / page / match score and a rolling log
- Tap anywhere outside the unlock bar to temporarily raise brightness, then it fades back
- Swipe the bottom bar to the right to unlock
- Fallback unlock: if the device is locked with the power button and unlocked again,
  the overlay is dismissed automatically (unguarded watchdog polling, see below)

**Runtime**
- Shizuku integration for privileged input injection and shell access
- Heavy-damage guard: the party condition tags are matched on **every frame**, and the run
  stops the moment 重傷 (heavy damage) is seen, so いざ出陣 is never tapped with a damaged party
- Crash log: the stack trace is stored and replayed into the log on the next launch, without
  needing a PC
- Abnormal stops save a screenshot named down to the millisecond (`MMdd_HHmmss_SSS`), and the
  same file name is printed in the log so the two always match

## Requirements

| Item | Value |
| --- | --- |
| Android | 11+ (`minSdk 30`, `targetSdk 33`) |
| JDK | 17 |
| Gradle | 7.6.3 (wrapper included) |
| Shizuku | required, must be running and authorized |
| Reference virtual display | 2772 x 1280, dpi 512 |

## Build

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Install

1. Install Shizuku and start it (wireless debugging or root).
2. Install the APK.
3. Grant the app notification, overlay and storage permissions.
4. Open AutoTR, authorize Shizuku when prompted, then pick the game and start a task.

## How a run works

1. The pilot captures the virtual display roughly every second.
2. Template matching identifies the current screen (`編成`, `行軍`, `戦闘結果`, `本丸`, …).
3. Each recognised screen is looked up in a **flow table** and its action list is executed.
4. The loop repeats from step 1.

The flow table ships inside the APK (`app/src/main/assets/flow.txt`) and can be overridden
without rebuilding:

```
/storage/emulated/0/刀剑新版脚本/流程.txt
```

Entries in the external file replace built-in entries with the same screen name, and new
screen names are appended. Restart the pilot for changes to take effect.

Behaviour worth knowing:

- One run is capped at **240 seconds**; when the cap is reached the pilot stops by itself and
  has to be started again.
- An unrecognised screen, or a recognised screen with no actions in the flow table, stops the
  loop and saves a screenshot instead of guessing.

## Project layout

```
app/src/main/java/com/touken/vdtest/
  MainActivity.java     UI: task page, config management, task editing, settings
  VdService.java        foreground service, virtual display driver, blackout controller
  BlackoutActivity.java full-screen overlay activity (clock, log, swipe unlock)
  Pilot.java            task state machine and per-step actions
  VdCore.java           virtual display, input and storage helpers
  Matcher.java          template matching / OCR entry points
  State.java            shared runtime state
  RemoteActivity.java   remote control activity
  Crash.java            crash handler and screenshot capture
app/src/main/assets/tpl/  image templates used for matching (file names are Chinese)
app/src/main/assets/flow.txt  built-in flow table (screen -> actions)
```

## Versioning

- `versionName` follows `v0.0xx` and increases by one for every delivered build
- `versionCode` increases monotonically and is independent of `versionName`
- Every released build is tagged in git (`v0.141`) and attached to a GitHub Release,
  so a tag always maps to one specific APK

## Roadmap

- [x] Virtual display skeleton, Shizuku input injection
- [x] Configuration management, task page editing, blackout overlay
- [x] Sortie loop driven by the flow table: era / map selection, formation injury guard, battle screens
- [ ] Team rotation, expedition, daily mission and reward claiming automation
- [ ] Resource lookup and guide pages (currently placeholder screens)

## Notes

- The template images under `app/src/main/assets/tpl/` keep their original Chinese file
  names because those names are referenced directly from the matching code. Renaming them
  requires a coordinated change in the source.
- The external flow directory is still called `刀剑新版脚本` (the project's former name). The
  path is kept on purpose so existing installations keep working; it will be aligned with the
  new name in a later version.
- Screen-off mode does not power off the panel. A non-root app cannot cut panel power on
  modern Android, and letting the system sleep pauses the game, so AutoTR keeps the screen
  awake behind a black overlay instead.

## Disclaimer

This project is not affiliated with, endorsed by or sponsored by DMM, Nitroplus or any
related rights holder. Game titles, characters and assets belong to their respective
owners; no game assets are redistributed here.

It is published for personal study and research. Automating an online game may violate its
terms of service and can lead to account suspension. Use it at your own risk; the author
takes no responsibility for any loss of account, data or device.

## License

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE).

You may use, study, modify and redistribute this project. If you distribute a modified
build, you must also publish its source under the same license and keep the original
copyright notice. Builds published under a different name are not produced or endorsed by
the original author.