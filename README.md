# 答辩伴答

Android-first defense rehearsal assistant for importing thesis materials, transcribing foreground speech, importing vivo 小V帮记 shared transcripts, and generating grounded answer outlines.

## Current capabilities

- Import TXT and DOCX thesis content locally.
- Foreground Android speech recognition with manual examiner/student speaker mode.
- Import 小V帮记 text through Android Share; labeled turns such as `老师提问：` and `学生回答：` are normalized when present.
- Optional OpenAI-compatible answer endpoint, with local outline fallback.
- Optional SSE streaming output. New questions, new speech, changed materials, and backgrounding invalidate old answers and streamed chunks.
- GitHub Releases update check. The app opens the APK asset from the latest public release for user-confirmed installation.

## Important limits

vivo 小V帮记 does not expose a verified public third-party realtime transcript API to this app. The integration is therefore Share-based, not an internal live-stream hook. Android speaker diarization is not guaranteed; use the speaker buttons or trusted labels from the imported transcript.

## Build locally

```powershell
./gradlew assembleDebug
```

The release workflow is triggered by pushing a tag matching `v*`. It builds a signed APK from the GitHub Actions signing secrets and attaches it to the GitHub Release.

## Updating

1. Make and test a change.
2. Bump `versionCode` and `versionName` in `app/build.gradle`.
3. Commit and push the change.
4. Create and push a tag, for example `v0.3.0`.
5. GitHub Actions publishes `defense-assistant-v0.3.0.apk` to the Release.

The app's “检查 GitHub 更新” button reads the public latest Release API and opens that APK asset. It intentionally does not silently install updates.

