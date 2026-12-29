# Chat TV

An open Android TV and Google TV client for Telegram, written in Kotlin with Jetpack Compose, TDLib and Media3. It plays the videos in your own Telegram chats and channels, and translates their subtitles into any language with AI. It also runs on phones, in landscape.

No trackers, no ads, and no server of its own. [PRIVACY.md](PRIVACY.md) lists everything it sends and where.

It is an unofficial client. It isn't made or endorsed by Telegram.

## All features

### Finding videos
- Sign in with a QR code or a phone number. Two-step passwords work too.
- Home rows for your chats and channels, with pictures, and **See all** for each one.
- Your Telegram folders.
- **Find a chat** on the home screen, and **Search in this chat** inside a chat.
- Separate lists for **Videos**, **Files** and **Music**.
- **Refresh** to show new messages without restarting the app.

### Playing
- Starts while the video is still downloading.
- Shows the download speed, the downloaded size, how many seconds are buffered and about how long until it starts.
- Choice of audio track and subtitle track, if the file has several.
- Remembers where you stopped.
- Says why when a video or its sound can't be played on the device.

### Screen size
Open **Screen** while a movie plays.
- **Auto maximize** finds black bars and enlarges the picture to remove them.
- **Height**, **Width** and **Both** change the size by hand, from 70% to 200%.
- **Lock this size** keeps your size for every movie. **Normal size** goes back.

### Subtitles and translation
Open **Subtitles** while a movie plays.
- Translates the subtitle tracks stored in the movie file, with a choice of track.
- Reads subtitles that are part of the picture, free on the device or with AI.
- Reads 22 languages on the device, including English, Malayalam, Hindi, Tamil, Telugu, Kannada, Arabic, Spanish, Chinese, Japanese and Korean.
- Translates into any language. You can type one that isn't listed.
- Live translation: starts with the scene you're watching and goes on while you watch.
- Shows the **Translated** or **Original** text, or **Off**.
- Saves the text and translations for each movie, so nothing is done twice. An interrupted translation continues where it stopped.
- Works without an API key, through any AI chat.
- Exports and imports `.srt` files, as a file or through your Saved Messages.
- A small **CC** icon while it's reading, which you can hide.
- Keeps the screen clear. If something fails, a short note appears and the full report goes to your Saved Messages.

### AI
- Claude, Gemini, OpenAI, or any service with an OpenAI-style API, such as OpenRouter.
- Shows the models that your key can use, with a filter.
- Remembers one key and one model for each provider. Keys are encrypted on the device.
- Waits and tries again when a free plan's limit is reached.
- Offers the replacement with one press when Gemini retires a model.

### Chat
- **Enable chat** turns on chat for one channel or chat, and **Turn off chat** turns it off again.
- Read messages, write messages, and play videos straight from the chat.

### Remote control and touch
- Everything can be reached with a TV remote. The keyboard opens only when you press OK on a text box.
- On a phone, long press to copy or paste. Text boxes for keys and messages also have a **Paste** button.

## Install on a TV

1. Copy `ChatTV-<version>.apk` to the TV, for example with a USB stick or a "send files to TV" app.
2. Open it on the TV and allow installing from that app if asked. Install new versions over the old one, so that you stay signed in.
3. Sign in with the QR code: on your phone, open Telegram > Settings > Devices > Link Desktop Device.

## Set up the AI

You need this once on each device. Keys aren't shared between your phone and your TV. To use the app without a key, go to [Translate without an API key](#translate-without-an-api-key).

### 1. Get an API key

| Provider | Where to create the key | Good to know |
|---|---|---|
| Gemini | [aistudio.google.com](https://aistudio.google.com) | Has a free plan with limits |
| Claude | [platform.claude.com](https://platform.claude.com) | Paid by use |
| OpenAI | [platform.openai.com](https://platform.openai.com) | Paid by use |
| Other | Your provider's website, such as [openrouter.ai](https://openrouter.ai) | Also needs the provider's address |

A chat subscription, such as ChatGPT Plus, usually isn't the same as API access. Plans and prices change, so check the provider's website.

An API key works like a password. Don't share it or post it in a chat.

### 2. Add it to the app

1. Open **AI settings** on the home screen, or in the **Subtitles** panel of a movie.
2. Choose **Claude**, **Gemini**, **OpenAI** or **Other**.
3. For **Other** only, enter the address of the service. It has to start with `https://`, for example `https://openrouter.ai/api/v1`.
4. Enter the key, or copy it and press **Paste**. Then press **Save key**.
5. Wait for **The key works. Choose a model below.**

### 3. Choose a model

Press a model in the list. **Filter models** helps if the list is long. Later, **Show models** opens the list again.

- Small, fast models (often called *flash*, *lite*, *mini* or *haiku*) usually cost less and are enough for most subtitles.
- Larger models usually translate better, but cost more.
- **AI reads the pictures too** needs a model that can read images.

### 4. Choose the languages

- **Translate into** is the language you want to read.
- **Translate from** is the language of the subtitles you see in the movie.

To change providers, press another one. Each keeps its own key and model. **Remove key** deletes the key from the device.

### If the AI doesn't work

| Message | What to do |
|---|---|
| Doesn't offer this model | Choose another model, or press **Use ... and translate again** in the **Subtitles** panel |
| The key was rejected | Create a new key and save it again |
| The account is out of credit | Add credit on the provider's website, or use another provider |
| The usage limit was reached | Wait. The app tries again by itself. Or use another model or provider |
| Can't reach the provider | Check the internet connection, and the date and time of the device |

## Translate a movie

Play the movie, open **Subtitles**, and choose the way that fits:

| The movie has | Use | Cost |
|---|---|---|
| Selectable subtitles | **Translate this movie's ... subtitles to ...** at the top | AI, text only |
| Subtitles that are part of the picture | **Live translation: read here, translate with AI** | AI, text only |
| Picture subtitles that the device reads badly | **AI reads the pictures too (costs more)** | AI, text and pictures |

Then press **Close** and keep watching. Keep the app open while it works.

### Translate without an API key

1. Get the text: **Get their text only, free** for selectable subtitles, or **Read here only, free** for subtitles in the picture.
2. Press **Copy part 1 of ...** and paste it into any free AI chat. The instructions for the AI are included.
3. Copy the AI's whole answer, go back to the app and press **Paste translation**.
4. Do the same with the other parts.

On a TV it's easier with a file: press **Send .srt to Saved Messages**, translate the file on your phone or computer, send the translated `.srt` to your Saved Messages, then press **Import from Saved Messages** on the TV.

### If it doesn't work

The app sends a report to your own Saved Messages. It holds no movie names, chat names or keys. The same report is under **Subtitles > Reading report**.

## Build it

You need JDK 17 or newer (the one in Android Studio works) and the Android SDK with platform 36.

The project needs two small text files that aren't in Git, because they hold private values. Create both in the project's root folder, next to `settings.gradle.kts`.

| File | Holds | Needed for |
|---|---|---|
| `local.properties` | Where the Android SDK is, and your Telegram API values | Every build |
| `keystore.properties` | Where your signing key is, and its password | Signed release builds only |

### Set up local.properties

1. Sign in at <https://my.telegram.org> with your phone number.
2. Open **API development tools** and create an app. Any title and short name will do.
3. Copy the **api_id** (a number) and the **api_hash** (32 letters and digits).
4. Create `local.properties` with this content, and put in your own values:

   ```properties
   sdk.dir=C\:\\Users\\YourName\\AppData\\Local\\Android\\Sdk
   telegram.apiId=12345678
   telegram.apiHash=0123456789abcdef0123456789abcdef
   ```

- Android Studio may have created this file already, with only the `sdk.dir` line. Then add the other two lines.
- On Windows, write `\\` for each `\` and `\:` for the `:` in `sdk.dir`. On macOS or Linux it's a normal path, such as `/Users/yourname/Library/Android/sdk`.
- Don't put quotes around the values.
- Build again after changing them. Without them the app still builds, but you can't sign in to Telegram.

### Set up keystore.properties

You need this only for a signed release APK, which is the one to install on a TV.

1. Create a signing key, once. Run this in PowerShell in the project's root folder. It asks for a new password and your name:

   ```powershell
   & "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore release.jks -alias chattv -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Create `keystore.properties` with this content, and put in your own password:

   ```properties
   storeFile=release.jks
   storePassword=your-keystore-password
   keyAlias=chattv
   ```

- `storeFile` is the path of the key file, starting from the project's root folder.
- `keyAlias` has to be the same name as after `-alias` in the command.
- The key and the key file must have the same password. `keytool` does this by default.
- If the password has a `\` in it, write `\\`.

**Back up `release.jks` and `keystore.properties` somewhere safe.** Updates only install over the old app if they're signed with the same key, and a lost key can't be recreated. If you already have a key, keep using it and don't run the command again.

### Build the app

| To get | Run | Result |
|---|---|---|
| A test build | `.\gradlew.bat :app:assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` |
| A signed APK for a TV | `.\gradlew.bat :app:assembleRelease` | `app/build/outputs/apk/release/app-release.apk` |
| A signed bundle for Google Play | `.\gradlew.bat :app:bundleRelease` | `app/build/outputs/bundle/release/app-release.aab` |

A test build and a release build have different signatures, so one can't be installed over the other.

### Keep these private

Never commit or share `local.properties`, `keystore.properties` or the `.jks` file. Git ignores all three. To check, run `git status`: none of them should be listed. Built APKs contain your `api_id` and `api_hash`, so share those only with people you trust.

## Test it

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

The device tests need an emulator. Don't run them on a phone or TV you use, because they can sign you out and delete saved subtitles. See [.claude/skills/device-tests](.claude/skills/device-tests/SKILL.md).

## Build your own Telegram TV app from this

You can use this project as a starting point, with or without an AI coding tool.

1. Fork or clone the repository, and open the folder in Android Studio or Claude Code.
2. Create your own [local.properties](#set-up-localproperties) and [signing key](#set-up-keystoreproperties). Never use somebody else's.
3. Change the app's name, its icon, and the `applicationId` in `app/build.gradle.kts`.
4. In `CLAUDE.md`, replace the parts about devices, delivery, the signing certificate and current state with your own. In `deliver.sh`, replace the certificate too. Claude Code reads `CLAUDE.md` and the skills in `.claude/skills` by itself.

Before you give your app to other people, read the [Telegram API terms](https://core.telegram.org/api/terms). This project doesn't meet all of them yet: for example, it doesn't show the official sponsored messages that apps with channels must support. The name can't contain "Telegram" unless "Unofficial" comes before it.

Use it only for videos that you have the right to watch.

## How it's organised

| Folder | Contents |
|---|---|
| `app/src/main/java/com/telegramtv/telegram` | Sign-in, chats, media and messages, through TDLib |
| `app/src/main/java/com/telegramtv/player` | Streaming, audio choice, zoom, download speed |
| `app/src/main/java/com/telegramtv/subtitles` | Finding, reading, translating and saving subtitles |
| `app/src/main/java/com/telegramtv/ai` | One small client for all AI providers, and the encrypted keys |
| `app/src/main/java/com/telegramtv/ui` | Screens, in Jetpack Compose |
| `tdlib` | Telegram's library, built from source. See [tdlib/README.md](tdlib/README.md) |
| `.claude/skills` | Repeatable steps for testing, releasing and finding problems |

[CLAUDE.md](CLAUDE.md) explains the decisions behind the code and the problems already solved.

## Privacy

The app talks to Telegram and, only if you use AI, to the provider you choose. The developers receive nothing. [PRIVACY.md](PRIVACY.md) has the full list, and shows where to check it in the code.

## Known limits

- Selectable subtitles stored as images (PGS, VobSub) can't be translated yet.
- A movie has to download before its subtitles can be read, so reading can't get ahead of a slow connection.
- Free AI plans limit requests. The app waits and tries again, but a long movie can take a while.

## Built with

[TDLib](https://github.com/tdlib/td), [Media3](https://github.com/androidx/media), [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android), [Jetpack Compose](https://developer.android.com/compose) and [ZXing](https://github.com/zxing/zxing).

## License

The code of this project is under the [MIT License](LICENSE). Files from other projects keep their own licenses: TDLib in `tdlib` (Boost Software License 1.0), OpenSSL inside its compiled files (OpenSSL License), and the Tesseract language files in `app/src/main/assets/tessdata` (Apache License 2.0).
