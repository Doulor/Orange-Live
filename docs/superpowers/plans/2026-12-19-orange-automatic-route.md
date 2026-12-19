# Orange Live 0.6.0 automatic routing and Web orb implementation plan

**Goal:** Open the installed app without a route prompt or public configuration, prefer direct and use the existing Worker when unavailable. Use the Web admin sphere as the Android icon.

**Architecture:** Keep the preferred server separate from the active transport in `Session.kt`. Pin custom or paired connections. Only an unpaired official direct connection may switch to the official Worker, before sending business frames. Bind the ticket, configuration and context to the destination. Preserve the recorder, gated PCM and staged text across a switch. Use the existing developer page, accessible via seven taps. Render the existing `.orb` CSS into a transparent drawable and adaptive launcher foreground with a warm background.

**Stack:** Compose, Kotlin, OkHttp, Robolectric, Android adaptive icons, local Chromium.

- [x] Replace the old upgrade prompt assertions in `OrangeUiTest.kt` and `HistoryTest.kt`. In `DictationTest.kt` verify that an invalid 200 admission, socket failure and direct timeout start a single Worker attempt; 401/403/429, custom servers and manual Worker selection never redirect. Check that late callbacks cannot reopen a closed call or send a message twice. Run `:app:testDebugUnitTest` for the affected classes and confirm the old implementation fails.
- [x] Update `Session.kt`, `Chat.kt`, `Settings.kt` and `Language.kt`. Eliminate the route prompt, public settings row and stale troubleshooting copy; retain explicit developer overrides. Handle direct transport failures without retrying submitted messages. Bound the new fallback and microphone buffer together.
- [x] Read `.orb` from `worker/admin.mjs`, render locally, and use the result in `AndroidManifest.xml` and the about screen. Increment the build code without changing 0.6.0. Check adaptive crop and launcher package resource.
- [ ] Run `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`, validate the live route responses, scan before committing, package and verify signing and the upgrade. Preserve the previous APK and both server archives. No production infrastructure changes for this UI update.

## Build 7 acceptance evidence

- The prior client failed 8 of the 29 selected checks. The complete updated offline suite passed 63 tests with no skips. Lint reported 21 UseKtx warnings, no errors. The packaged icon uses the Web orb, a background and a monochrome layer.
- A separate opt-in Robolectric check used the Android Session with the real public endpoints and a synthetic keyboard message, no microphone or saved credentials. Direct returned HTTP 200 without a ticket at 512 ms. Backup returned a ticket at 3,063 ms, setup completed at 10,252 ms and a reply was observed at 11,626 ms. Exactly one user message was submitted. This is not a device latency test.
- On the restored Worker, one synthetic Mandarin PCM run completed two turns in deep mode on one socket and recalled the first answer. A standard PCM test timed out; standard text-to-audio had worked. Companion still closed before setup. No evidence of provider policy or key status can be inferred from a generic close.
