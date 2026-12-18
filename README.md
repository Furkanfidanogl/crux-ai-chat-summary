<div align="center">

# Crux

**Ask a question across photos, documents and recordings.**<br>
Keep the sources and the conversation together on Android.

[Watch in English](docs/media/crux-en.mp4) &nbsp; · &nbsp; [Türkçe izle](docs/media/crux-tr.mp4) &nbsp; · &nbsp; [Google Play](https://play.google.com/store/apps/details?id=com.furkanfidanoglu.cruxaisummarize)

</div>

---

## One conversation, three sources

Imagine you have a sales report, a price sheet and a photo of the latest display. Attach all three, check the previews, then ask **“Which products grew fastest, and which ones are missing from the display?”** Follow up in the same chat, or reopen the original files to check the numbers.

| When you want to… | In Crux |
| --- | --- |
| Compare documents | Attach up to three files. Remove or replace any of them before sending. |
| Catch up on a recording | Attach the audio and ask for decisions, deadlines or open questions. |
| Read an article quickly | Paste its link and choose a short overview or a detailed summary. |
| Dictate a question | Review the live transcript, edit it, then send or discard it. |
| Keep a question out of history | Start a temporary chat. It skips personal memory and chat history. |

<details>
<summary><strong>Türkçe · Crux ile neler yapabilirsin?</strong></summary>

Bir satış raporunu, fiyat listesini ve raf fotoğrafını aynı mesaja ekle. **“Satışı en hızlı artan ürünlerden hangileri rafta yok?”** diye sor. Rakamları kontrol etmek istediğinde belgeleri sohbet geçmişinden yeniden açabilirsin.

Bir ders kaydından çalışma notları çıkarabilir, bir yazının bağlantısını paylaşarak kısa bir özet isteyebilirsin. Sorunu sesle yazdırdığında göndermeden önce metni düzenleyebilirsin. Geçici sohbet, kişisel hafızanı kullanmaz ve geçmişinde görünmez.

[42 saniyelik Türkçe tanıtımı izle](docs/media/crux-tr.mp4)

</details>

## Inside the project

| Directory | Responsibility |
| --- | --- |
| [Android](app/src/main) | Java, XML layouts and View Binding. Chat, document readers, dictation and account controls. |
| [Server](functions) | Node.js 22 callable functions. Authenticated requests, file ownership, usage limits and subscription checks. |
| [Device tests](app/src/androidTest) | UI flows, synthetic attachments and speech-recognition scenarios. |
| [Server tests](functions/test) | Request validation, retry behavior, subscription state and account deletion. |

## Run locally

Use Android Studio with its bundled JDK, Android SDK 37 and Node.js 22. The minimum Android version is 8.0 (API 26).

1. Create a separate Firebase development project. Register the Android application ID from [the app module](app/build.gradle.kts) and place your own configuration in `app/google-services.json`.
2. Install the server dependencies and run the local checks from the repository root.

```sh
npm --prefix functions ci
npm --prefix functions test
bash gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

3. For integration tests, install the Firebase CLI and use the local demo project. The emulator suite needs a compatible Java runtime.

```sh
firebase emulators:exec --config firebase.local.json --project demo-crux-p02 \
  --only auth,firestore,storage \
  'cd functions && STORAGE_EMULATOR_HOST=http://127.0.0.1:9199 node --test test/*.test.cjs'
```

The demo project uses synthetic data. Building a debug APK alone does not configure a live backend. Use a dedicated test device or emulator for instrumentation.

## Privacy and credentials

Temporary chats still require server processing. Use sample files for testing. Keep signing keys, local configuration and production credentials outside version control. Server secrets belong in Secret Manager. Never put them in the Android package, a test fixture or a public issue.
