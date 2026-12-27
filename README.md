# Tamlil (תמליל)

Android app that transcribes Hebrew WhatsApp voice messages **on the phone itself**. Free, with no
account and no server: the recordings never leave the device.

**[Download the latest APK](https://github.com/SirSpacePickle/tamlil-android/releases/latest)**

Long-press a voice message in WhatsApp → Share → **תמלול הודעה**. The transcript opens in a popup over
the chat, and is kept in the app's history. Close the popup early and the transcript arrives as a notification instead.

- Several messages can be shared at once; they are transcribed in order.
- A message that was already transcribed is shown from the history right away.
- Works offline after the model is downloaded once (1.6 GB).
- Built-in benchmark for comparing models and settings on a recording of your own.

## Requirements

- Android 10 or later, 64-bit.
- **A recent flagship-class chip.** The engine is compiled for Armv8.6 with i8mm, dotprod and fp16.
  On older chips the app installs but crashes when it starts transcribing.
- About 2.5 GB of free storage for the full model and the Q8 copy the app makes from it.

## How it works

[whisper.cpp](https://github.com/ggml-org/whisper.cpp) runs
[ivrit.ai](https://huggingface.co/ivrit-ai/whisper-large-v3-turbo-ggml)'s Hebrew fine-tune of
whisper-large-v3-turbo. The app downloads the model on first launch and quantizes it to Q8 on the phone.
For short messages the audio window is shortened to fit, which is much faster than Whisper's fixed
30 seconds but can cost some accuracy.

## Build

Needs JDK 17+, Gradle 8.14, and the Android SDK with NDK 27.2.12479018 and CMake 3.22.1.

```sh
git clone https://github.com/ggml-org/whisper.cpp third_party/whisper.cpp
git -C third_party/whisper.cpp checkout c331e9ca30b539cb5104150cabd654b6d6cd011c
gradle assembleRelease
```

The APK is written to `app/build/outputs/apk/release/Tamlil-<version>.apk`. Use that exact whisper.cpp
commit: the build applies a small patch to it (`patches/`) for real progress reporting and faster model loading.

Without a keystore the APK is signed with your debug key. To use your own key, put it in
`keystore/tamlil.jks` (alias `tamlil`) and set `TAMLIL_STORE_PASSWORD` and `TAMLIL_KEY_PASSWORD` in
`~/.gradle/gradle.properties`.

GitHub Actions also builds every push; the APK is attached to the run under **Actions**.

## License

[MIT](LICENSE).

## Third-party

- whisper.cpp / ggml: MIT, Copyright (c) 2023-2026 The ggml authors. `app/src/main/cpp/quantize.cpp` is adapted from its `quantize` example.
- KleidiAI: Apache-2.0 (downloaded by ggml's build).
- ivrit.ai model: Apache-2.0 (downloaded by the app, not included here).

Not affiliated with WhatsApp or Meta.
