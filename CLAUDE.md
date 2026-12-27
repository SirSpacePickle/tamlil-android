# Tamlil: notes for Claude Code

On-device Hebrew transcription of WhatsApp voice messages. Kotlin + Compose, whisper.cpp through JNI.
See README.md for what it does and how to build. **This repository is public.**

## Rules

- **Commits:** author and committer are `SirSpacePickle <SirSpacePickle@users.noreply.github.com>`. Never use a real
  name or personal email, in commits or in files. Check `git config user.email` before committing.
- **Before every push** run `bash .github/check-privacy.sh`. CI runs it too, but by then the push is already public. It
  finds email addresses and key files, not other private details: read the diff for those, this file included.
- **Never commit** `keystore/`, passwords, `local.properties`, or transcripts and recordings of real messages.
- **Version:** every APK that gets installed needs a higher `versionCode` and `versionName` in `app/build.gradle.kts`.
  The version is part of the APK file name (`Tamlil-1.13.1.apk`).
- **Package name:** `com.sirspacepickle.tamlil` since 1.13.0 (before: `com.spacepickle.tamlil`). Don't change it again:
  a new package name is a new app, so users lose the model and history. The JNI function names in `jni.cpp` contain it.
- **Signing:** updates install only if signed with the original key. CI takes it from the repository secrets
  `TAMLIL_KEYSTORE_BASE64` and `TAMLIL_KEYSTORE_PASSWORD`. A `-debugkey` APK can't update the installed app.
- **Changelog:** add every change a user would notice to `CHANGELOG.md` under "Unreleased", in plain English.
- **Releasing:** raise the version, rename "Unreleased" in `CHANGELOG.md` to `<version> - <date>` with a new empty
  "Unreleased" above it (the release fails without that section), push to `main`, and wait for the build to pass. Then
  run the **Build APK** workflow on `main` with `release` on (`gh workflow run build.yml -f release=true`, or the button
  under Actions). It builds, creates the tag and publishes. Pushing a matching tag (`v1.13.0`) also works. Releases are
  public: do this only when asked to release that version.
- **No fake progress.** Show only measured progress; no estimates from elapsed time.
- The app is called **תמליל** (Tamlil, "transcript"). **תמלול** is the action of transcribing: keep the two apart.
- UI text is Hebrew, right to left. Join labels that mix numbers and Latin text with `rtlJoin()` (`ui/Theme.kt`),
  otherwise the bidi algorithm separates numbers from their units.

## Layout

- `ui/ShareActivity`: popup that receives the share. `ui/MainActivity`: history. `ui/SettingsActivity`, `ui/BenchmarkActivity`.
- `WorkService`: foreground service with the queue, model download and quantization. `TranscribeJob`: one transcription.
- `engine/Transcriber`: model loading, splitting, audio window, threads. `engine/ModelManager`: model files.
- `app/src/main/cpp`: JNI and quantization.
- `patches/apply_whisper_patch.cmake`: edits whisper.cpp at configure time (per-step progress hook, choice of weight
  repacking). It matches exact text, so moving to a new whisper.cpp commit means checking the patch, and updating the
  commit in README.md and `.github/workflows/build.yml`.

## Decisions, and what they rest on

Measured on a Dimensity 9500 phone with one 15 s message. Later runs were on a low battery, so treat them as rough.

- **Q8 is the default model.** Load + processing about 6.5-7.4 s from cold, against 12 s for the full model. Q5 is the slowest.
- **KleidiAI is off by default** ("טעינה מהירה" on = `extras2` 3). It saves 0.5-1 s of processing but adds 6-9 s of loading.
- **6 threads.** 4 is clearly slower; 6 and 8 are equal within noise.
- **Shortened audio window** (`audioCtxFor`): about twice as fast as the full 30 s window.
- **Audio over 28 s is split at pauses** into parts of up to 26 s, so the end doesn't cost a second, mostly silent window.

## Tried and rejected: don't bring back without asking

- Automatic transcription through notification access: Play Protect blocks installing the APK.
- Watching WhatsApp's folder for new files: rejected, because it only works when WhatsApp downloads media automatically.
- An accessibility button inside WhatsApp: rejected, because Play Protect has to be paused to install it.
- Streaming the text while it is written: too jumpy.

## Known problems, most important first

1. **Accuracy was never measured.** The benchmark's "text same" compares only the 3 runs of one setting, not settings
   with each other. At least one short message got worse after the audio window was shortened. Compare every setting
   with the full model and full window, then choose the margin in `audioCtxFor` again.
2. `History.save()` overwrites `history.json` in place. If the app is killed mid-write the history loads as empty and the
   next save erases it. Use `AtomicFile`.
3. `Transcriber.unload()` waits for the transcription lock on the main thread, so changing the model or "טעינה מהירה"
   during a transcription freezes the settings screen.
4. `BenchmarkActivity.onDestroy()` calls `Transcriber.cancel()`, which also aborts an unrelated transcription.
5. The service holds a wake lock for the whole "keep the model in memory" period.
6. No check for i8mm at startup: on older chips the app crashes instead of saying it isn't supported. When fixed, update
   README.md and the release text.
7. Leftovers to remove: the Q5 model, the live-text code (`nativePartialText`, `JobState.Working.text`), `ShareShortcut`,
   the unused `ProgressListener`.

1.12.3 changed how the progress notification is posted and removed, after it got stuck on "כותב…". The cause was
inferred from the code and never reproduced, so check there first if it happens again.
