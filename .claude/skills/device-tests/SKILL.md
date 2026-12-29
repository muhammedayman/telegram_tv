---
name: device-tests
description: Run Chat TV's checks - unit tests, lint, and instrumented tests on the emulator. Use after changing app code, when a test fails, or before a release. Never runs on a real phone or TV.
---

# Device tests

Run from the project root in Git Bash:

```bash
bash .claude/skills/device-tests/scripts/check.sh            # everything, about 5 minutes
bash .claude/skills/device-tests/scripts/check.sh unit       # unit tests and lint only, about 1 minute
bash .claude/skills/device-tests/scripts/check.sh OwnSubtitlesTest            # one test class
bash .claude/skills/device-tests/scripts/check.sh 'RemoteTest#keyboardOpensOnlyAfterOk'   # one test
```

Run the full set in the background. The script starts the emulator if none is running, and leaves it on. Stop it with `adb -s emulator-5554 emu kill`, but only if you started it.

It prints `CHECKS PASSED` only if everything passed. Anything else is a failure, and the text above it says why.

## Rules

- The script only talks to a device whose name starts with `emulator-`. Keep it that way: installing tests on the user's phone can sign them out and delete saved subtitles. Never use `connectedAndroidTest` while the phone is plugged in.
- Don't run Gradle or a second set of tests at the same time. The results become unreliable.
- If a test fails, find out why. Run it alone a few times to see whether it depends on the others, and tell the user if the cause stays unknown.

## What covers what

| Test | Covers |
|---|---|
| `BurnedInTest` | Finding and reading text in the picture, the whole live translation, key encryption |
| `OwnSubtitlesTest` | Subtitle tracks in the file, both translate buttons, a retired AI model |
| `RemoteTest` | Remote control, black bars, zoom, keyboard |
| `PasteTest` | Pasting text |
| `TdlibLoadsTest` | Telegram's native library |

`TestVideo.kt` makes the test movies: `recordVideo` for an `.mp4` with drawn text, `makeMkv` to add subtitle tracks. The AI is replaced through `SubtitleMaker`'s `translator` parameter, so tests need no key.

When the text isn't found on a screen, it may be further down the panel: accessibility only lists what is visible, so press Down until it appears.
