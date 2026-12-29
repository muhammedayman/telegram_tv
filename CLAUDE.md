# Chat TV: project memory

Android TV app (package `com.telegramtv`, label "Chat TV", project name TelegramTV) that streams the user's Telegram videos and translates subtitles. Features, setup and folders are in [README.md](README.md). This file holds what the code doesn't say.

## Standing rules

- **Deliver every app change:** raise the version, run all checks, install on the user's phone, and copy the signed APK to the phone's `Download/apps`. Use the `release` skill. The user moves the APK from there to the TV.
- **Never uninstall the app or run instrumented tests on the phone or TV.** That signs the user out and deletes saved subtitles. Device tests run on the emulator only, with the `device-tests` skill.
- **Never print, commit or ask for secrets in chat:** `local.properties` (Telegram API values), `keystore.properties`, `release.jks`, and AI keys. The user types keys, codes and passwords themself.
- **The signing key can't be replaced.** Updates need the same one. The release certificate's SHA-256 begins with `8444294c`.
- **The TV isn't connected to the PC.** Work from photos and the reading report. Say plainly what hasn't been tested on the real TV.
- Explain things to the user in simple English, using the names of the buttons on screen.

## The user's devices

- **TV:** TCL Smart TV Pro, Android 14, 32-bit (`armeabi-v7a`), about 2.4 GB of memory, MediaTek decoders. Its hardware decoder can play a movie and read it a second time at about 4.8 times playing speed.
- **Phone:** Samsung, Android 16. It has the *debug-signed* build, so the release APK can't be installed over it. The release APK is only copied there as a file.

## Decisions and why

- **Two kinds of subtitles.** Most shared movies have selectable text tracks, which `EmbeddedSubtitles` takes from the file. Only burned-in ones need `BurnedInScanner` and Tesseract. When a movie has text tracks, every translate button must use them. Searching the picture instead looked like "nothing happens" on the TV.
- **Zoom is drawn by the app.** The TV's video hardware ignores a `SurfaceView` that is larger than the screen, without an error. `ScreenZoom` switches to a `TextureView` only while zoomed.
- **Reading and translating run side by side**, so a slow AI can't stop reading. `LiveTranslation` does the scene being watched first, makes few requests because of free plans, and never gives up unless the error is permanent.
- **Lines are matched by start time**, not by position in the list, because reading can start mid-movie and fill in the beginning later.
- **An empty "finished" result doesn't count.** It once blocked a movie from ever being read again.
- **Reading starts at the scene being watched.** TDLib downloads a file at one position at a time, and that part is the one that's there. `TelegramMediaSource` never takes the download away from the player.
- **AI calls are plain HTTP** so that one client covers all providers. If Gemini retires a model, its error names a replacement, and the app offers it as a button.
- **The screen stays clear.** Problems show for a few seconds and the full report goes to the user's Saved Messages. The report must never contain movie names, chat names or keys.
- **Remote control:** text fields come last in a row and open the keyboard only after OK. Opening a panel takes focus away from the player's own controls.
- `tv-material` is used only for text and theme. Buttons are the app's own `Pill`.

## Traps

- `MediaExtractor.release()` closes its data source, so the scanner wraps it before trying another decoder.
- Android reports a failed read as the end of the video. Check `MovieSource.failure` when a scan ends.
- `catch (e: RuntimeException)` also catches `CancellationException`. Throw that one again.
- Running Gradle during emulator tests makes them unreliable.
- `RemoteTest` failed once because its video didn't appear, before any zoom. It hasn't come back and the cause is unknown.
- `PasteTest` fails now and then (2 of 9 runs alone on 2026-12-29): the second paste leaves the old text, `expected:<9> but was:<11>`. The cause is unknown. `PasteField` reads the clipboard at each press, so a lost tap is more likely than old text. On a failure, look at `cache/pasted.png` before running it again.
- In Git Bash, set `MSYS_NO_PATHCONV=1` before `adb` commands with `/sdcard` paths.
- TDLib's Java classes and `.so` files must be from the same build. See [tdlib/README.md](tdlib/README.md).

## State on 2026-12-29

- Version 1.9 (versionCode 10) is the latest. All 17 device tests passed.
- Confirmed on the TV: zoom, and taking 1930 English lines from a movie's own track.
- Not confirmed yet: a finished Gemini translation on the TV (the chosen model had been retired), and the automatic report to Saved Messages.
- Ideas not started: translating image subtitles (PGS, VobSub), opening PDFs, ZIP files and photos.

Update this section after each release.
