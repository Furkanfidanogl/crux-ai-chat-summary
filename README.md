<div align="center">

# Crux

**Compare up to three files in one conversation.**<br>
Ask a question on Android, then reopen the source to check the answer.

[Watch in Turkish](https://cruxai.netlify.app/demo/crux-tr.mp4) &nbsp; · &nbsp; [Watch in English](https://cruxai.netlify.app/demo/crux-en.mp4) &nbsp; · &nbsp; [Get it on Google Play](https://play.google.com/store/apps/details?id=com.furkanfidanoglu.cruxaisummarize)

[Türkçe](#türkçe) · [English](#english) · [Project structure](#project-structure) · [Local setup](#local-setup) · [Security](#security)

</div>

---

## Türkçe

[42 saniyelik tanıtımı izle](https://cruxai.netlify.app/demo/crux-tr.mp4) · [Destek](https://cruxai.netlify.app/tr/support/) · [Gizlilik](https://cruxai.netlify.app/tr/privacy/)

> **“Satışı en hızlı artan ürünlerden hangileri rafta görünmüyor?”**

Satış raporunu, fiyat listesini ve raf fotoğrafını aynı mesaja ekle. Ardından **“Bunlardan hangileri 500 TL’nin altında?”** diye sor. Fiyatları kontrol etmek için sohbet geçmişinden listeyi yeniden aç.

- **Dosyalar** · Bir mesaj için en fazla üç dosya seç. Göndermeden önce önizle ve istemediklerini çıkar.
- **Ses** · Toplantı kaydından kararları ve teslim tarihlerini çıkar. Sorunu sesle yazdırıp göndermeden önce düzenleyebilirsin.
- **Bağlantılar** · Bir yazının adresini yapıştır. Kısa özeti veya ayrıntılı anlatımı seç.
- **Geçici sohbet** · Konuşma geçmişe eklenmez ve kişisel hafıza kullanılmaz. Mesajlar yanıt oluşturmak için sunucuda işlenir.

## English

[Watch the 42-second demo](https://cruxai.netlify.app/demo/crux-en.mp4) · [Support](https://cruxai.netlify.app/en/support/) · [Privacy](https://cruxai.netlify.app/en/privacy/)

> **“Which of our fastest-growing products are missing from the shelf?”**

Attach a sales report, a price list and a photo of the display. Follow up with **“Which of those cost less than ₺500?”** Reopen the price list from your chat history to check the numbers.

- **Files** · Preview up to three attachments and remove any you don’t need before sending.
- **Audio** · Pull decisions and deadlines from a meeting recording. Dictate a follow-up and edit the transcript before sending.
- **Links** · Paste an article URL and choose a brief overview or a detailed summary.
- **Temporary chat** · The conversation stays out of your history and skips personal memory. The server still processes your messages to respond.

---

## Project structure

| Directory | Responsibility |
| --- | --- |
| [Android](app/src/main) | Java, XML layouts and View Binding. Chat, document readers, dictation and account controls. |
| [Server](functions) | Node.js 22 callable functions. Authenticated requests, file ownership, usage limits and subscription checks. |
| [Unit tests](app/src/test) | Local checks for conversation data and message formatting. |
| [Device tests](app/src/androidTest) | UI flows, synthetic attachments and speech-recognition scenarios. |
| [Server tests](functions/test) | Request validation, retry behavior, subscription state and account deletion. |

## Local setup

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

## Security

Use synthetic files and a separate development project for tests. Keep signing keys and local configuration outside version control. Store server credentials in Secret Manager. Never include them in the Android package, fixtures, logs or public issues.

[Report a vulnerability privately](https://github.com/Furkanfidanogl/crux-ai-chat-summary/security/advisories/new). Include the affected version and steps to reproduce with sample data. Omit account identifiers, purchase receipts and private files.
