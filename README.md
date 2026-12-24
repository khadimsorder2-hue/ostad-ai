# Ostad v10.4 — Autonomous Voice-First Android AI Agent

Ostad v10.4 upgrades Ostad v9.1 into a modular, voice-first, autonomous Android AI agent engineered for native Kotlin performance and low-RAM 32-bit (`armeabi-v7a`) Android devices.

## Key Capabilities (v10.0)

- **Universal Honest Agent Brain (v10.4)**:
  - **`TaskCompletionGate` generalized to 11 task categories** (messaging, call, email, file/download, reminder/alarm/calendar, system settings, navigation, media, app-open, search, generic) — DONE is accepted only with per-category tool evidence; unproven DONE is rejected once with corrective guidance and forced into an honest FAIL on the second attempt.
  - **`BlockageDetector`**: 35+ failure-screen patterns (EN + BN — "No contacts found", "No results", "Something went wrong", "Permission denied", "পাওয়া যায়নি"…) are detected in any app's screen text and injected as explicit brain hints: the affected step has NOT succeeded — retry differently, ASK_CONFIRM, or FAIL. A success followed by a later blockage is voided (last-evidence rule).
  - **Real-state verification for settings**: SET_VOLUME/SET_BRIGHTNESS outputs include the actually-applied value ("verified now: 70%"); torch keeps last-known state.
  - **Prompt hardening**: per-category proof table in the system instruction; missing essential parameters (name/number/amount/filename/destination) must be ASK_CONFIRMed, never invented; DONE is forbidden for BLOCKAGE_DETECTED steps.
- **Honest Agent Brain (v10.3)**:
  - **Interactive clarification loop**: `ASK_CONFIRM` no longer terminates the task — the orchestrator speaks the question, waits up to 30s on `pendingSteeringQueue` for a voice reply (`awaitingClarification` routes all bubble speech as an answer), then continues the SAME task with `USER_ANSWER` context. Silence ends with an explicit spoken timeout, never silent failure.
  - **`TaskCompletionGate`**: DONE declarations are evidence-checked — messaging tasks require contact resolution + chat open + send action proof; unproven DONE is rejected once (reflection note to the model) and forced into an honest FAIL on the second attempt.
  - **`LOOKUP_CONTACT` tool**: resolves a spoken person name to a phone number from device contacts (exact → contains → Levenshtein fuzzy), so messaging flows use deterministic numbers instead of blind WhatsApp UI search; CONTACT_NOT_FOUND triggers an ask, never an invented number.
  - **Mandatory TTS on every terminal outcome** (FAIL/ERROR/TIMEOUT/OFFLINE/INCOMPLETE/ASK_TIMEOUT/CALL/SMS) — the agent always speaks what happened.
  - **Brain prompt hardening**: never invent contacts; on blocked steps ASK or FAIL honestly; resume the same task from the user's spoken answer.
- **UI Experience Refresh (v10.2)**:
  - Update / Permission / Studio tiles now live at the end of the **INTELLIGENCE MODULES** grid on Home (the floating on-screen buttons were removed).
  - Fully border-free design — every card, button, input, chip, bubble and nav bar stroke stripped (14 drawables + 12 programmatic borders).
  - **Default voice-pack selectors**: separate offline vs online engine choice (`voiceEngineOffline` = bundled eSpeak Bangla, `voiceEngineOnline` = Gemini Lite) with a new **AUTO connectivity mode** in `VoicePlayer.resolveVoiceEngine()` — online picks the online pack, no-network falls back to the offline pack (Gemini selections degrade to bundled TTS when offline).
  - **Premium Hands-Free orb** (`ui/PremiumOrbView`): multi-stop glass body, glow bloom, rim light, rotating dual arcs, specular highlight, breathing pulse and state-aware glow/symbols; static render when Reduced Motion is on.

- **Modular Autonomous Brain (`agent/`)**:
  - `AgentStateMachine` (11 synchronized lifecycle-safe states: `IDLE`, `LISTENING`, `THINKING`, `PLANNING`, `WAITING_FOR_CONFIRMATION`, `EXECUTING`, `VERIFYING`, `RECOVERING`, `COMPLETED`, `FAILED`, `CANCELLED`).
  - `SecurityGateway` (unified `LOW`/`MEDIUM`/`HIGH` risk classifier and single-use 2-minute confirmation tokens across Main UI, Chat, Voice, Wake Word, Floating Bubble, Accessibility, Background, and Scheduled routes).
  - `ToolRegistry` & `ToolDispatcher` (dynamic schema-validated tool registry with 50+ tools, per-tool timeouts, verification hooks, and execution telemetry).
  - `TaskPlanner` (multi-step planning with resumable SQLite JSON checkpoints and `canSafelyAutoResume()` safety guard).
  - `ErrorRecoveryEngine` & `VerificationEngine` (categorized error handling, exponential backoff, non-idempotent high-risk retry guard, and post-action UI verification).
  - `SpecialistRouter` (8 lightweight in-process specialist profiles: Research, Android Control, Browser, Communication, File Manager, Productivity, Memory, Diagnostic).
- **Hands-Free Voice & Offline Speech**:
  - Barge-in speech interruption across `MainActivity`, `AiChatActivity`, and `HandsFreeBubbleService`.
  - Shared `VoicePlayer` with pending-init speech queue and reading speed support.
  - Crash-safe `OstadOfflineTts` (`libostad_espeak.so` + bundled `espeak-ng-data`) with `Throwable` JNI guard and main-thread callback dispatch.
  - Android 14+ compliant `OstadWakeWordService` with configurable wake phrase, exponential backoff, and notification Stop action.
- **UI Automation, Research & Offline Intelligence**:
  - `AgentAccessibilityService` with password-field protection, coroutine cancellation guards, double-click, drag, and foreground package awareness.
  - `ResearchAgent` (native `HttpURLConnection` web research + DuckDuckGo Lite + prompt-injection isolation) and `FileReaderHelper` (TXT, MD, CSV, JSON, XML, DOCX, basic PDF).
  - `LocalMemoryDb` v3 singleton with `long_term_memory`, `voice_history`, `research_notes`, `task_checkpoints`, `execution_analytics`, and `reminders` tables.
  - AES-256-GCM encrypted API keys and App PIN (`SecurePrefs`).
- **In-App Update Center (`UpdateCenterActivity` + `util/AppUpdateManager`)** (new in v10.1):
  - Startup auto-check against the GitHub Release of `khadimsorder2-hue/ostad-ai` (`releases/latest`), plus a floating **⬆ Update** button on Home and a dedicated **আপডেট সেন্টার** screen.
  - Full update info card: latest vs current version (versionName + versionCode), APK size, publish date and the Bangla release-note changelog.
  - **Install permission is requested BEFORE any download starts** — `REQUEST_INSTALL_PACKAGES` ("Install unknown apps" via `ACTION_MANAGE_UNKNOWN_APP_SOURCES`); when the user returns from Settings the download starts automatically.
  - Live download progress (percent, MB downloaded / total MB, speed) with cancel support, saved to internal `files/updates/` (no storage permission needed) and served to the system installer through `FileProvider`.
  - **Install Now** button prompts `ACTION_INSTALL_PACKAGE` for the downloaded APK; ABI-aware asset pick (armeabi-v7a / arm64-v8a) with universal fallback.
  - Machine-readable release metadata line `__OSTAD_META__ {"versionCode":21,"versionName":"10.1"}` in the release body drives version comparison; covered by `AppUpdateManagerTest`.

## Build & Verification

### GitHub Actions CI/CD (Recommended)
Push to `main`/`master` or trigger **Build & Verify Ostad v10.0 Autonomous APK (ARMv7 32-bit)** manually in GitHub Actions. The workflow runs:
1. `gradle :app:testDebugUnitTest --no-daemon`
2. `gradle :app:lintDebug --no-daemon`
3. `gradle :app:assembleDebug --no-daemon`
4. `gradle :app:assembleRelease --no-daemon` (plus `zipalign` + `apksigner` v1/v2/v3 signing if `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` secrets are set)

### Local Build (JDK 17 + Android SDK 35)
```bash
gradle :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Release Signing (important for In-App Updates)
Android only installs an update over an existing app when the APK signatures match. This repo commits a release keystore at `signing/ostad-release.keystore` so every build (local + CI) signs with the same key:
- Keystore: `signing/ostad-release.keystore` • Alias: `ostadsky` • Store/Key password: `ostad10release`
- Local signing (same steps as CI): `zipalign -f -p 4 <unsigned.apk> <aligned.apk>` then `apksigner sign --ks signing/ostad-release.keystore --ks-pass pass:ostad10release --ks-key-alias ostadsky ...` (v1+v2+v3)
- ⚠️ The keystore is committed deliberately for personal signature continuity (hobby distribution). For Play Store or higher security, rotate to `KEYSTORE_BASE64` GitHub secrets and remove the file.
- For a new release: bump `versionCode`/`versionName` in `app/build.gradle.kts`, publish a GitHub Release tagged `v<versionName>`, name APK assets `Ostad-v<version>-vc<versionCode>-{universal|armeabi-v7a|arm64-v8a}.apk`, and add the `__OSTAD_META__ {"versionCode":N,"versionName":"X.Y"}` line at the end of the release notes (the In-App Updater parses it; it is stripped from the visible changelog).

See `docs/OSTAD_V10_MASTER_REPORT.md` for the full audit report, bug fixes, architecture breakdown, acceptance matrix, and Android OS limitations.
