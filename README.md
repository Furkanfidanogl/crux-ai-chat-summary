<div align="center">

# Crux

**Ask a question across photos, documents and recordings.**<br>
Keep the sources and the conversation together on Android.

[Watch in Turkish](https://cruxai.netlify.app/demo/crux-tr.mp4) &nbsp; · &nbsp; [Watch in English](https://cruxai.netlify.app/demo/crux-en.mp4) &nbsp; · &nbsp; [Google Play](https://play.google.com/store/apps/details?id=com.furkanfidanoglu.cruxaisummarize)

</div>

---

## Türkçe

[42 saniyelik tanıtımı izle](https://cruxai.netlify.app/demo/crux-tr.mp4) · [Destek](https://cruxai.netlify.app/tr/support/) · [Gizlilik](https://cruxai.netlify.app/tr/privacy/)

Bir satış raporunu, fiyat listesini ve raf fotoğrafını aynı mesaja ekle. **“Satışı en hızlı artan ürünlerden hangileri rafta yok?”** diye sor. Rakamları kontrol etmek için belgeleri sohbet geçmişinden yeniden açabilirsin.

- Bir mesajda üç dosyaya kadar önizle, gönderirken yalnızca istediklerini tut.
- Toplantı kaydından kararları, sorumluları ve teslim tarihlerini çıkar.
- Bir yazının bağlantısını yapıştırıp kısa veya ayrıntılı bir özet seç.
- Sorunu sesle yazdır, metni kontrol edip düzenle veya sil.
- Geçici sohbet açtığında konuşma geçmişe eklenmez ve kişisel hafızan kullanılmaz.

## English

[Watch the 42-second demo](https://cruxai.netlify.app/demo/crux-en.mp4) · [Support](https://cruxai.netlify.app/en/support/) · [Privacy](https://cruxai.netlify.app/en/privacy/)

Attach a sales report, a price sheet and a photo of a store display. Ask **“Which of our fastest-growing products are missing from the shelf?”** Reopen the original files from your chat history to check the figures.

- Preview up to three files per message and remove any you don’t need before sending.
- Turn a meeting recording into a list of decisions, owners and deadlines.
- Paste an article link and choose a short or detailed summary.
- Dictate a question, review the transcript and edit or discard it.
- Start a temporary chat to leave the conversation out of history and skip personal memory.

---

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
