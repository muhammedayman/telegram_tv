# Privacy

Chat TV has no server of its own, no analytics, no ads and no trackers. Its developers receive nothing from it.

This describes the source code in this repository. A changed copy, or an APK from someone else, may behave differently.

## Where data goes

| Where | What is sent | When |
|---|---|---|
| Telegram | Your sign-in, and what any Telegram client needs to load chats and videos. Messages that you write | While you use the app |
| Your own Saved Messages in Telegram | A problem report: app version, device model, memory, subtitle languages, errors, and sometimes the last subtitle line that was read. Subtitle files, when you press the button for it | When subtitles fail, or when you press a button |
| The AI provider that you choose | Your API key, the subtitle text and the language you want | Only when you use AI |
| The same AI provider | Pictures of the subtitle area of the movie | Only with **AI reads the pictures too** |
| GitHub, or jsDelivr if GitHub can't be reached | A request for a language file. Like any website, they see your IP address | The first time some languages are read on the device |

The app doesn't add your name, phone number, chat names or movie titles to AI requests. Subtitle text can itself hold private things if the video is private, so don't use AI for such videos. The AI provider's own privacy policy applies to what it receives.

**To send nothing to an AI provider**, don't add a key, and use **Get their text only, free** or **Read here only, free**.

## What stays on the device

- The Telegram session, downloaded videos, saved subtitles and settings are in the app's private storage.
- API keys are encrypted with a key from the Android Keystore.
- Android backup is off, so none of this is copied to a cloud backup.
- Uninstalling the app deletes it. To end the session at Telegram too, open Telegram on your phone, then Settings > Devices.

## Permissions

Internet access, network state, and keeping the device awake. The app doesn't ask for contacts, location, camera, microphone or your files.

## Check it yourself

All direct connections are opened in two files: [AiClient.kt](app/src/main/java/com/telegramtv/ai/AiClient.kt) and [PhoneReader.kt](app/src/main/java/com/telegramtv/subtitles/PhoneReader.kt). Everything else goes through TDLib, Telegram's own library. The compiled TDLib files are in `tdlib`, with the [steps to build them yourself](tdlib/README.md).
