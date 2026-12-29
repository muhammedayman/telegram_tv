---
name: release
description: Build, sign and deliver a new version of Chat TV - raise the version, run every check, install on the user's phone and copy the signed APK to its Download/apps folder for the TV. Use after every change to the app, or when asked for an APK, a bundle or a new version.
---

# Release

1. In `app/build.gradle.kts`, raise `versionCode` by 1 and `versionName` (1.9, then 1.10).
2. Run the `device-tests` skill in full. Go on only after `CHECKS PASSED`. Don't edit app code after that, or run it again.
3. Deliver:

   ```bash
   bash .claude/skills/release/scripts/deliver.sh --dry-run   # builds and checks the files, leaves the phone alone
   bash .claude/skills/release/scripts/deliver.sh             # also installs and copies
   ```

   `DELIVERED` means that the copy on the phone matches the build and the app opened. If the phone isn't connected, ask the user to plug it in, then run it again.
4. Update "State" in `CLAUDE.md`.
5. Tell the user in simple words: where the file is (`Download > apps > ChatTV-<version>.apk`), what changed, what to press on the TV, and what hasn't been tested there.

Commit or push only when the user asks.

## Rules

- The phone has the debug-signed app, so it gets the debug build, and the release APK only as a file. If an install fails because the signatures don't match, stop. Never uninstall to make it fit.
- The script stops if the release certificate isn't the known one, because the TV would refuse the update.
- Don't print `keystore.properties` or `local.properties`.
