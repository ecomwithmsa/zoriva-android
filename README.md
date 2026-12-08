# ZORIVA AI for Android

The ZORIVA companion app for Android phones. It shows the ZORIVA app from zorivaai.com (same account, companion, AI, tasks)
and adds a small native bridge (`window.ZVAndroid`) so Zoriva can:

- listen and speak with Android's own speech recognition and voices,
- open installed apps by name (WhatsApp, YouTube, Chrome, Camera, Settings, any app),
- open links such as WhatsApp chats with a message ready (the owner taps Send).

## Build

Every push to `main` is built by GitHub Actions (free) and published under **Releases** as `ZORIVA-AI.apk`.

## Install on a phone

1. Open the latest release on the phone and download `ZORIVA-AI.apk`.
2. Tap it. Android asks to allow installs from this source: allow it, then tap Install.
3. Open ZORIVA AI, allow the microphone, and sign in with your ZORIVA email and password
   (Google's sign-in button does not work inside apps like this; use email sign-in).

## Safety

Nothing is sent, called or deleted on the owner's behalf. Links open in the right app and the owner confirms there.
