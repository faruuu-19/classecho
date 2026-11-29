# ClassEcho Android - 0.5

Offline classroom capture → timestamped transcript → notes and deadline drafts → on-device review → local reminders and explicit export. Native Java UI, Android SQLite, MOSS-Transcribe-Diarize and an isolated llama.cpp JNI library. Recording, transcription, notes, and local reminders run on the phone. Google Classroom, Drive sharing, and Gmail use the phone’s internet connection directly; no relay, USB debugging, laptop, or paid AI API is required.

## Use

1. Install the APK. Connect Google Classroom and choose an active teaching class before the recording controls appear. Each recording keeps its class and account in lecture history. Classroom sign-in uses Google Play services on the phone. Record with permission, close to the speaker. A microphone foreground service keeps recording active when minimized.
2. **Stop & process** closes recording, prepares non-overlapping audio windows, transcribes them, then analyzes the transcript. No inference runs while recording.
3. **Lectures** contains saved sessions, source playback, transcript corrections, editable notes and deadline review.
4. Every recognized spoken date creates a reminder draft, including date-only announcements. Missing/ambiguous dates prompt source-audio review. Opening a saved lecture refreshes date drafts without rerunning inference. Confirm each task's displayed evidence and date/time with the review checkbox and Confirm button. No reviewer name is required. Ambiguous dates need an explicit choice. No task reminder is created before approval.
5. Review and approve the completed transcript and notes separately before sharing `.md`, `.json` or approved `.ics` deadlines through the Android share sheet/email app. Class emails are queued only after the teacher reviews a complete recipient/message preview and explicitly presses Send. Reminder emails use only the approved dates and reminder times from that reviewed send. Reviewer identity is not authenticated.

## Models

The active pipeline uses **MOSS-Transcribe-Diarize Q4_K** for English/Urdu code-switching speech and **Qwen3.5-2B Q4_K_M** for notes and announcement extraction. Both run on the phone without internet. This APK targets **arm64-v8a** and is tuned for the Infinix X682C (Hot 10), whose FP16 and dot-product CPU support was verified over USB. Previous Whisper/Qwen2.5 weights are no longer used.

Exact weight URLs, byte counts, SHA-256 hashes and runtime commits are pinned in `config/active-models.json`. MOSS is 535,272,448 bytes; Qwen is 1,280,835,840 bytes (about 1.82 GB combined). Qwen uses the Unsloth GGUF conversion of Qwen's model. Download on the computer:

```powershell
python scripts/download_active_models.py
```

Preview 0.4 downloads both pinned models automatically on first launch using Android DownloadManager. Wi-Fi is the default; using mobile data requires an explicit in-app choice. Downloads persist across process restarts, show progress, and are promoted to ready files only after byte-count and SHA-256 verification. The Setup tab provides retry controls; users never choose or import model files. Keep about 2.4 GB free for first-time setup. Existing verified models are reused without downloading again. Developer USB installation scripts may still preinstall models to speed up testing; no development server is needed for model setup.

MOSS retains its default recognition instruction: an explicit Roman Urdu prompt degraded a tested mixed-language excerpt. The native bridge supports the experimental instruction only under the developer benchmark language `roman-test`. On Android 10+, non-Latin portions still returned by the model are romanized for display using local ICU transforms and common Urdu spellings. This display conversion is approximate, not translation; English and numeric text are preserved. Original segment text and raw model output remain stored for evidence review and editing. Android 8/9 use the direct model instruction but keep original script if it does not comply.

MOSS timestamps are stored in milliseconds. Raw model output and its model ID are saved with each completed window. Speaker tags such as `S01` are anonymous and local to an inference window; `W<window>:S01` preserves that scope. Labels are shown in the transcript and exported as `speaker` / `speakerScope` in JSON. They do not establish a teacher's identity across sections.

Qwen thinking is disabled with the model's explicit empty `<think>...</think>` assistant prefix, matching its `enable_thinking=false` chat template. The JSON grammar applies to the following answer. Analysis checkpoint keys include the model hash and prompt version, so old model results are not reused as new AI output.

Qwen uses a 3,072-token context with up to 1,024 generated tokens, CPU inference with 4 threads, token-budgeted transcript chunks and JSON grammar constraints. Weights remain memory-mapped, and CPU weight repacking is disabled to avoid an extra model-sized allocation. Generated quotes and segment references are checked against source text. A model date phrase that does not match its source is replaced with the verified announcement quote for human review; unsupported model dates never drive date proposals. Notes use one citation-validated summary pass, with model/source-keyed reuse shared with email generation. Failed results remain labelled extractive notes and can be retried; successful checkpoints are reused. Clock variants such as spoken “five P M”, 5 PM, 5:00 PM and 17:00 are normalized before numeric-grounding checks. Generated notes remain drafts requiring human review. A phone smoke test transcribed 28.26 seconds in 251.88 seconds plus 3.76 seconds of model loading; this is slow for long lectures. It is a functional test rather than a transcription-accuracy benchmark.

## Data and recovery

- App-private SQLite stores lectures, audio parts, windows, transcript segments and edit history, revisioned notes, analysis units, tasks, reminders and the scheduling/cancellation outbox.
- Raw 16 kHz mono PCM is appended to a new part per recording/resume, flushed and synced every two seconds. It uses about 115 MB per hour. Recording requires 300 MB free and stops below 100 MB free. There is no five-minute recording cap.
- New audio windows are at most 30 seconds, with cuts shifted to an earlier quiet interval to bound MOSS memory on the phone. Windows do not overlap. Low-energy windows are skipped; this simple RMS filter is not neural VAD and needs microphone testing.
- A successful transcription window and its segments commit in one transaction. Analysis units checkpoint individually. Completed units are reused on Continue. Cancelling discards the unfinished unit, not completed work.
- Recording continues in a microphone foreground service with pause/resume controls and a partial wake lock. User-started transcription, notes processing, and email drafting continue in a processing foreground service, including while the screen is off. Completion, pause, and failure results have separate notifications that open the relevant lecture tab. The in-app bar reports completed sections within the current stage; model loading is indeterminate. Completed sections are checkpointed. Android force-stop or process termination requires **Continue / retry processing** on the saved lecture. Android 15 limits background media processing to six hours; a timeout requests a checkpointed pause.
- Transcript edits increment the source revision. Notes become stale; affected drafts require re-extraction or refreshed evidence. Approved tasks become `needs_recheck` while existing reminders remain. Explicit task edits revoke approval and cancel old reminders.
- Scheduling/cancellation uses SQLite intent plus deterministic PendingIntent URIs. Reconciliation runs on launch, return to foreground, approval/edit, reboot, package replacement and manual refresh. Retrying replaces the same alarm rather than duplicating it.
- Reminders use Android's inexact idle-capable alarms. Delivery can be delayed by Android/XOS. Notification denial is shown as `blocked_permission`; deadlines can still be approved. Force-stop prevents normal alarm/boot behavior until the app is opened again. On re-open, future alarms are rearmed. `time_passed` does not claim a notification was seen.
- Delete audio preserves written results. Delete lecture cancels its reminders and removes its database records and raw audio. Explicitly exported copies are independent files in the receiving app.
- Existing 0.1 recordings/transcripts migrate into lecture history on upgrade. Keep the same application ID and signing key; uninstalling deletes private data.

## Native architecture

```
MainActivity → ClassEchoApp
                 ├─ LectureRecorder → PCM parts → SQLite
                 ├─ Pipeline → AudioWindows → Asr JNI → MOSS
                 │                        ↳ window + segment checkpoint
                 ├─ Pipeline → Extraction / DateRules
                 │          → LocalLlm JNI → llama.cpp / Qwen
                 │                        ↳ analysis-unit checkpoint
                 ├─ Review → Reminders → outbox → AlarmManager / NotificationManager
                 └─ Approved export → read-only ContentProvider → Android share sheet
```

The two native engines build in separate Gradle modules with private ggml symbols to avoid linking conflicting ggml versions. Only one model is loaded at a time. Models are released after each pipeline stage.

## Build and install

JDK 17+, Android SDK platform 36, NDK 27.1.12297006 and CMake 3.22.1. Set `sdk.dir` in `local.properties`.

```powershell
python scripts/prepare_active_runtimes.py
.\gradlew.bat assembleDebug
adb devices
python scripts/install_active_phone.py
```

Pinned runtime commits are in `config/active-models.json`. The preparation script clones those revisions plus MOSS's pinned ggml submodule and applies `config/moss-classecho.patch`. The patch releases MOSS graph scratch memory on close and rejects decoding that never reaches EOS. The Android CMake build uses `config/android-cpu.cmake`: ARMv8.2 FP16 and dot-product instructions verified on this Infinix. Set that file to `armv8-a` for a portable build for other ARM64 phones. It avoids upstream's forced host-native/llamafile flags. Native libraries hide their separate ggml symbols. Licenses ship in assets/licenses.

Database version 3 adds classroom metadata; version 2 added speaker metadata and raw window output without deleting version 1 lectures. Existing completed transcript windows remain intact on upgrade; a new recording uses MOSS. Android 8+; install updates with `adb install -r` to retain private data.

## Checks

`tests/LogicTest.java`: date ambiguity, Urdu dates, timezones, calendar escaping/folding, evidence checks and audio-window continuity/silence. `python -m unittest discover -s tests -v`: actual SQLite DDL uniqueness, deletion/outbox retention and atomic checkpoint rollback.

`app/src/androidTest` exercises Android SQLite revision/approval rules, reminder replacement/cancellation and native offline MOSS/Qwen inference. Run against a dedicated test database and the pinned models; do not run destructive instrumentation fixtures against personal lecture data. Use `python scripts/test_active_phone.py` for a USB end-to-end test on the saved clip (or supply a PCM path). The test uses staging files and leaves saved lectures unchanged.

Phone acceptance: test English and Urdu-English clips (60 seconds, then 5 minutes), silence, pause/resume, process cancellation/restart, approval/rejection, transcript edits after approval, reminder permission denial, changed dates, app swipe-away/reboot and offline exports. Measure speed, battery, heat and transcription quality on the Infinix rather than inferring them from RAM.

## Remaining boundaries

No iOS app, teacher/speaker identification, neural noise reduction, or automatic Google Calendar sync. Task detection is a heuristic plus optional model extraction; it can miss or over-detect announcements. Evidence verification checks literal grounding, not semantic correctness. These are reasons to review drafts, not validated performance claims.

## Phone-only Google connection and email jobs

Create an **Android OAuth client** in the existing Google Cloud project with package `org.classecho.app` and the SHA-1 of the APK signing certificate (`gradlew :app:signingReport`). No client secret or server URL is embedded in the APK. The current development/distributed APK uses the existing debug signing key; a differently signed release needs its own Android OAuth client registration. Google Classroom, Gmail and Drive APIs and the existing consent/test-user configuration must be enabled for that project.

Google Identity Services `AuthorizationClient` grants scoped access directly on the phone. Short-lived access tokens remain in memory; Play services handles refresh credentials. Account selection is explicit. Class roster access is restricted to teaching classes, and saved deliveries are isolated by the selected Google account.

The complete email and recipient preview is stored locally. Only Send creates delivery jobs. Recordings are copied into private storage, uploaded privately to Drive by a network-constrained Android job, and granted to the reviewed recipients before individual Gmail messages are sent. A frozen roster is rechecked before sending. Job and draft state live in `phone-mail.db`; uniqueness constraints make repeat queueing idempotent. An interrupted/ambiguous Gmail send becomes `uncertain` and is never automatically resent. Future reminder jobs are separate from the immediate lecture email count.

Android JobScheduler persists pending network jobs across reboots and requests expedited execution for immediate jobs when supported. Jobs wait for connectivity and retry interrupted preparation with backoff. A revoked grant blocks jobs until the teacher reconnects. Sign out keeps already authorized jobs; Disconnect revokes access and cancels pending jobs on this phone. Delivery status and completion notifications distinguish sent emails, scheduled reminders, and sends that need checking.

Phone-only reminders require the phone to be online and Android to permit background execution. Android/XOS battery restrictions, force-stop, and power-off can delay them. Notifications require the user’s notification permission. No app can guarantee execution while force-stopped or switched off.

`PhoneMailTest` uses fake Google transport only. `BackgroundJobsTest` verifies a protected job survives Home and posts a tappable completion notification. Live verification must also cover native Google consent, roster loading without USB forwarding, foreground/background recording, screen-off processing, notification taps, and online/offline queue recovery. Tests must not send real student emails without explicit authorization.
