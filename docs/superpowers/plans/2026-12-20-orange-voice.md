# Orange Live Mandarin previews Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task, inline only. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Ship six comparable, offline Mandarin Live samples, recognizable voice style labels and local favorites, without changing the live protocol.

**Architecture:** A maintainer-only capture command gets a public ticket and requests one fixed phrase per approved voice. A bounded single-turn reader verifies output before staging WAVs outside the APK source. Android keeps its existing MediaPlayer and server allowlist. No private recordings, admin writes or network work on preview.

**Tech Stack:** Python 3.13, websockets 15, wave, Android Kotlin/Compose, Robolectric SDK 34.

---

### Task 1: Single-turn capture

**Files:** create `tools/test_voice_samples.py`, `tools/voice_samples.py`. Reuse `tools/live_smoke.py` admission without changing its privacy guarantees.

- [x] Exercise successful split PCM, punctuation-normalized captions, interruptions, incomplete replies, invalid sample rate, silence, clipped and short PCM. Run `python -m unittest tools.test_voice_samples -v` before adding the reader. A missing reader must fail the contract.
- [x] Implement `async def receive(ws)` with one turn, ≤12 s, signed 24 kHz mono, `base64.b64decode(..., validate=True)`, reject unexpected content, compare the output caption against `你好呀，我是小橙。今天过得怎么样？慢慢说，我在听。` ignoring punctuation. Scale active RMS with one bounded multiplier and leave peak headroom. Write only fresh files in `.reference/voice08` after validation.
- [x] Repeat offline suite until green. Run `python -m tools.voice_samples Kore Puck Aoede Charon Fenrir Zephyr` once sequentially against the worker; skip existing captures. Stop on throttling. Verify all six staged files with `wave.open`, 1 channel, 2 bytes, 24000 Hz, distinct and non-silent. Only then copy to `app/src/main/assets/voices/` and document source in `README.md`.
- [x] Scan staged changes and commit `feat(voices): capture verified Mandarin Gemini Live previews`.

### Task 2: On-device picker

**Files:** modify `app/src/main/java/live/orange/{VoicePreview,Settings,Session,Language}.kt`, `app/src/test/java/live/orange/LayoutTest.kt`, `app/build.gradle`.

- [x] Extend `eachPresetHasItsOwnSampleAndSeparatePreviewControl` with `ui.onNodeWithContentDescription("收藏 Puck").performClick()` and `ui.onNodeWithContentDescription("取消收藏 Puck").assertExists()`. Assert voice remains Kore, local preference restored, preview alone leaves session offline. Run `./gradlew.bat :app:testDebugUnitTest --tests live.orange.LayoutTest.eachPresetHasItsOwnSampleAndSeparatePreviewControl --offline --max-workers 2` and confirm missing controls fail.
- [x] Keep `val names=s.config?.voices ?: sampleVoices`, show a localized style for known names, move favorites first without adding unknown entries. Use the existing preference store with default false, retain selection semantics, preview lifecycle and pressed feedback. Show Gemini 4 Live and zh-CN provenance, not Chirp. Increment versionCode to 8, versionName to 0.6.1.
- [x] Repeat targeted tests and inspect the `voices` layout screenshot. Run `./gradlew.bat :app:assembleDebug :app:testDebugUnitTest --rerun :app:lintDebug --offline --max-workers 2 --console=plain --no-build-cache`, Python gateway and sample suites, Worker and renderer checks. Confirm the APK stores uncompressed WAVs matching source and the build 7 signing certificate. Copy to a new `out/Orange-Live-0.6.1-build8-debug.apk`, record SHA-256 and never replace build 7. Review full scan and commit `feat(android): compare and favorite offline Live voices`.

### Separate gates

- [x] Confirm the [official replication requirements](https://aistudio.google.com/docs/voice-replication): paid Tier 3 for Gemini 4 Live; authentic source and separate same-speaker consent; stored voices support deletion. Gemma quotas are neither a replication entitlement nor an evaluation of extraction accuracy.
- [ ] Verify actual project access and owner-scoped enrollment, use and revocation with a permitted project. No authenticated project was available for this step. No personal audio was collected, and no clone ID was put into the public list.

### Build 8 verification · 2026-12-20

- The public backup advertised six presets. All six produced one verified Mandarin turn apiece on the standard Live connection. The 36.21 s comparison includes a 500 ms gap between clips. Starts: Kore 0.00, Puck 6.54, Aoede 12.68, Charon 18.61, Fenrir 24.51, Zephyr 30.45 s. Windowed active RMS was −20.0 to −19.9 dBFS; this checks level, not subjective quality. No additional voices are advertised by the app.
- Android: 67 passed, 0 skipped, 22 UseKtx warnings, 0 lint errors. The layout test now verifies favorites using the Application preference store used by Session, not the separate Activity cache returned by Robolectric in a full run. Python: 23 passed; Worker: 22 passed; Skia preview check passed. Numbered virtual audio is not evidence of handset playback latency.
- `live.orange` 0.6.1 (8), 255,093,720 bytes, SHA-256 `6fc579e3d53f4691aaf66391fe22299f04779cb1bc7520a8d10a5eda11402c6b`. Signature matches build 7; 16 KiB alignment and all six uncompressed WAVs verified against capture and comparison. Device rejected the upgrade (`INSTALL_FAILED_ABORTED`); build 7 digest and user 0 data directories unchanged. Do not retry without user authorization. To revert an installed update, build the previous source with a higher versionCode and the same certificate; do not uninstall or clear data.
- The build 8 app update did not change server configuration or enable cloning. The operator subsequently deployed the Xi'an route. Direct JSON admission and companion initialization are now confirmed; see [post-deployment measurements](2026-12-19-orange-automatic-route.md).
