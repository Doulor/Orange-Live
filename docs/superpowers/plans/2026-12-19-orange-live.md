# Orange Live Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. No subagents, per user.

**Goal:** Build an installable Orange Live debug APK with local preview, real upstream gateway, practical settings and About.

**Architecture:** Compose Activity hosts a lifecycle-bound voice controller; a protocol codec separates Android audio and JSON. The Worker is the only model and provider authority. Build-time adaptation keeps the supplied material outside Git.

**Tech Stack:** Kotlin, AGP 8.13, Gradle 8.14.3, Android 34, Compose, OpenGL ES, OkHttp, Worker module and node:test.

---

### 1. Project and codec
- [ ] Create `settings.gradle`, `build.gradle`, `app/build.gradle`, `app/src/main/AndroidManifest.xml`, wrapper and launcher resources. Use `compileSdk 34`, `minSdk 26`, JDK 17 bytecode. Run `gradlew.bat :app:dependencies --configuration debugRuntimeClasspath` and check for unresolved modules.
- [ ] Write `app/src/test/java/live/orange/LiveTest.kt` first. Example contract: `assertEquals("hello", mergeDelta("hel", "lo"))`; reject unsafe origins before a token leaves the process. Run `gradlew.bat testDebugUnitTest` and expect the missing codec to fail.
- [ ] Create `app/src/main/java/live/orange/Live.kt`: parse setup, text, transcription deltas, PCM, interruptions; `fun mergeDelta(old: String, next: String) = if (next.startsWith(old)) next else old + next`. Re-run tests and expect green.

### 2. Server and session
- [ ] Create `worker/test.mjs`. Exercise `/config` authorization, disallowed setup, model enforcement and payload sanitization: `assert.equal((await gateway.fetch(new Request('https://app/config'), env)).status, 401)`. Run `node --test worker/test.mjs` before and after creating `worker/index.mjs`, `worker/wrangler.toml`. Never embed upstream credentials in requests to the phone.
- [ ] Implement `Audio.kt` and `Session.kt` in `app/src/main/java/live/orange/`. Record short frames at 16 kHz, queue 24 kHz playback separately; generation-guard callbacks and flush on interruption. Release when backgrounded. Verify with `gradlew.bat :app:compileDebugKotlin` and protocol tests.

### 3. UI and feedback
- [ ] In `app/build.gradle` adapt the root archive into generated shader assets and generate a SoundPool tone. In `Pet.kt` bind native rendering and a reduced-motion Canvas fallback; verify shader extraction with `gradlew.bat :app:mergeDebugAssets`.
- [ ] In `MainActivity.kt`, `Controls.kt`, `Chat.kt`, `Settings.kt` connect first-run reveal, interaction feedback, wave, transcript groups, input and nested settings. Validate these behaviors with `gradlew.bat :app:assembleDebug :app:testDebugUnitTest` plus device testing if authorized. Check: first launch large orb; subsequent small; permission denial still allows text; changing glass or audio preference persists; About shows build and privacy; no microphone remains on leaving.

### 4. Delivery
- [ ] Run `node --test worker/test.mjs`, `gradlew.bat testDebugUnitTest assembleDebug`, `apksigner verify --verbose` and `aapt dump badging` on the debug APK. Record actual results, build steps, server setup and unverified boundaries in `README.md`. Keep secret files, generated code, original template and binaries out of Git; provide APK separately.
