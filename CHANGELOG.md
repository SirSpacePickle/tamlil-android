# Changelog

The section of each version is copied into its GitHub release.

## Unreleased

## 1.13.1 - 2026-12-28

- No more notification when the popup is open and already shows the transcript. It still arrives if you close the popup
  before the transcription finishes.

## 1.13.0 - 2026-12-27

- The package name is now `com.sirspacepickle.tamlil`. **Android treats this as a new app:** it installs next to
  1.12.4 and older instead of updating them, downloads the model again, and starts with an empty history. Copy any
  transcripts you want to keep, then uninstall the old app.

## 1.12.4 - 2026-12-26

- The app's Hebrew name is now תמליל, matching Tamlil.
- Added the MIT license.

## 1.12.3 - 2026-12-26

- First public version.
- Fixed the progress notification staying on screen after a transcription finished.
