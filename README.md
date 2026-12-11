# ROYAL KING LIVE DUB — Android MVP

A starter Android app that listens to speech through the phone microphone, recognizes a selected source language, translates the recognized text into Tamil with Google ML Kit Translation, and reads the Tamil result using Android Text-to-Speech.

## Included in this MVP
- Premium black-and-gold Compose interface
- Source language selection (English, Hindi, Telugu, Kannada, Malayalam, French, Spanish, German, Japanese, Korean, Arabic, Chinese)
- Microphone speech recognition using Android SpeechRecognizer
- On-demand ML Kit translation model download
- Tamil text-to-speech playback

## Important limitations
- This is **not yet universal live audio dubbing**. It listens to sound picked up by the phone microphone.
- Capturing audio directly from YouTube, Instagram, browsers, or other apps is not implemented. Android playback capture is limited by Android version, source-app capture policy, audio usage, and DRM.
- SpeechRecognizer availability and offline behavior depend on the Android device and installed speech service. ML Kit language models must be downloaded before translation and supported language pairs vary.
- No lifetime-free guarantee can be made for third-party speech services or future platform changes. This project uses Android APIs and ML Kit; check their current terms before distribution.
- No APK is included. Build the APK from Android Studio.

## Build
1. Install Android Studio with JDK 17 and Android SDK 35.
2. Open this folder as a project.
3. Let Gradle sync.
4. Connect an Android phone and run the `app` configuration.
5. Grant microphone permission when prompted.

To build an APK: **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

## Package
`com.royalking.livedub`
