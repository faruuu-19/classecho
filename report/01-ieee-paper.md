# ClassEcho: On-Device Lecture Transcription, Notes, and Deadline Extraction for Low-Cost Android Phones

**Authors:** Faryalnet
**Affiliation:** Development Track Submission
**Contact:** faryalnet34@gmail.com
**Date:** November 29, 2026

---

## Abstract

We present ClassEcho, an Android application that turns a classroom lecture into a timestamped transcript, a grounded set of notes, and a list of deadline announcements — all without relying on a remote server. The system combines two open-weight models, **MOSS-Transcribe-Diarize** (Q4_K) for English/Urdu code-switched ASR with speaker diarization, and **Qwen3.5-2B** (Q4_K_M) for grounded note and task extraction, both compiled against **llama.cpp** and **ggml** with private-symbol Android shared libraries. A rule-based date parser, a SQLite checkpoint pipeline, and explicit human-in-the-loop review gates prevent unverified model output from reaching student-facing artifacts. The full pipeline runs on a low-cost Infinix Hot 10 (X682C, 4 GB RAM, arm64-v8a) at ~9× realtime for ASR. We report results from an on-device test matrix of **51 instrumentation tests (51/51 passing)**, five SQLite unit tests, and three pure-Java test suites covering logic, boundary, and model-integrity cases, alongside static analysis (Android Lint, 0 errors). The complete system, including a Vercel-hosted APK download site, is released as open source.

---

## Index Terms

On-device AI, Android, automatic speech recognition, large language models, code-switched Urdu-English, classroom applications, source-grounded extraction, privacy-preserving education.

---

## 1. Introduction

Classroom lectures routinely contain actionable deadlines ("quiz next Thursday at 5 PM", "kal tak assignment jama karwa dein") embedded in long stretches of instructional content. Students routinely miss these; teachers routinely repeat them. Existing solutions either (a) send the audio off-device for transcription with attendant privacy and cost concerns, (b) use English-only models that mis-transcribe Urdu-English code-switching, or (c) produce fluent but unverifiable summaries that a teacher cannot safely share with students.

**ClassEcho** targets this gap with a strict design constraint: *every AI output that a teacher might share with students must be traceable to a verbatim source segment on the device, and no AI output should ever reach students without an explicit teacher review.* To uphold this on a budget Android phone with no internet guarantee, the entire pipeline runs locally — recording, transcription, summarization, deadline extraction, and reminder scheduling — with Google Classroom/Gmail integration accessed directly from the phone when the teacher chooses to share.

The contributions of this paper are:

1. A production-ready Android pipeline that runs two quantized transformer models (MOSS + Qwen) sequentially on a 4 GB Android phone with private ggml symbol isolation to avoid linker conflicts.
2. A **checkpointed, resumable** pipeline that persists every window's transcription and every analysis unit to SQLite, allowing process kill/resume without redoing work.
3. A **source-grounded evidence validator** that rejects task and summary claims whose quoted evidence cannot be found verbatim in the source transcript, replacing bad quotes with the verified model output for human review.
4. **Explicit review gates**: reminders cannot be approved without a checkbox confirmation; classroom export is blocked when stale or conflicted deadline drafts remain.
5. A comprehensive test harness — 51 on-device instrumentation tests, 5 SQLite DDL tests, 3 pure-Java suites, and static analysis — executed on the actual deployment hardware.

---

## 2. System Design and Architecture

### 2.1 Top-Level Data Flow

```
Microphone → AudioRecord → LectureRecorder → PCM parts (16 kHz, mono, 16-bit)
                                              │
                                              ▼
                              Pipeline.transcribe()
                                              │
                              ┌──────────────┴──────────────┐
                              ▼                             ▼
                       AudioWindows.split()        Asr JNI (MOSS)
                       (≤30 s non-overlap,        + diarization
                       silence RMS filter,        per window
                       quiet-interval cuts)       ↓
                              │                 window+segments committed atomically
                              ▼
                       Pipeline.analyze()
                              │
                       ┌──────┴──────┐
                       ▼             ▼
                  scanTasks()    chunks → LocalLlm JNI (Qwen)
                  (rule-based    (English note generation,
                  fallback)     task extraction)
                       │             │
                       ▼             ▼
                  task dedupe   Pipeline.validate()
                  via           evidence-quote-fabrication rejection
                  EventDuplicates
                       │             │
                       └──────┬──────┘
                              ▼
                       task rows, note rows (with source_rev)
                              │
                              ▼
                       Teacher review UI
                       (per-task approve / reject / choose ambiguous date)
                              │
                              ▼
                       Reminders.schedule() → AlarmManager + outbox
                       Export via read-only ContentProvider
                       Optional: PhoneMail → Google Classroom/Drive/Gmail
```

### 2.2 Module Layout

The repository is organized into two Gradle modules with explicit JNI isolation:

- **`app/`** — Activity, UI, recording, persistence, MOSS JNI bridge (`app/src/main/cpp/bridge.cpp`), alarm scheduling, Google integration.
- **`llm/`** — llama.cpp JNI bridge for Qwen (`llm/src/main/cpp/bridge.cpp`).

Both modules build private copies of `libggml`. Even if they happened to share a ggml version, they intentionally hide their ggml symbols via `exports.map` so MOSS and llama.cpp never call into each other's bundled ggml.

### 2.3 Native Runtime and Quantization

| Component | Format | Bytes | Inference engine |
|---|---|---|---|
| MOSS-Transcribe-Diarize | Q4_K GGUF | 535,272,448 | ggml + custom MOOSS encoder |
| Qwen3.5-2B (Unsloth) | Q4_K_M GGUF | 1,280,835,840 | llama.cpp |


Exact byte counts, SHA-256 hashes, and runtime commit hashes are pinned in `config/active-models.json`. The first-launch downloader persists partial files across process restarts and only promotes them to the canonical model paths after both byte-count and SHA-256 verification succeed.

### 2.4 Persistence Schema (SQLite v3)

| Table | Purpose |
|---|---|
| `lecture` | One row per session, with revision monotonicity |
| `part` | Raw audio PCM fragment per (resume) |
| `window` | Non-overlapping ≤30 s slice queued for ASR |
| `segment` | One timestamped utterance emitted by MOSS |
| `unit` | Per-chunk analysis checkpoint |
| `task` | Each deadline draft with state (draft/needs_recheck/stale/approved/rejected/duplicate) |
| `reminder` | Per-task deterministic alarm intent |
| `outbox` | Cancel/schedule intents to reconcile on launch/return/approval/edit/reboot/refresh |

The `task.source_rev` field ties each deadline to the transcript revision that produced it. Any transcript edit bumps `lecture.revision`, which `EventDuplicates` then uses to invalidate stale drafts without losing approved reminders.

### 2.5 Concurrency Model

- `RecordingService` — foreground service with `MICROPHONE` type, holds a partial wake lock. AudioRecord writes PCM parts in 2-second flush intervals.
- `ProcessingService` — foreground service started on user request, bounded by Android 15's 6-hour background-media limit; processes windows and analysis units.
- Only one inference engine is loaded at a time; after the pipeline stage completes, the engine is closed and weights are released.

---

## 3. Implementation

### 3.1 Recording

`AudioRecord` is opened at 16 kHz mono PCM_16BIT, reading 6400-sample chunks. Audio is appended to a new PCM part per (start / resume) with periodic `FileDescriptor.sync()` every 2 seconds. The app stops if free space drops below 100 MB or if the user stops the recording.

### 3.2 Transcription

Each closed PCM part is split by `AudioWindows` into ≤30 s windows. Splits prefer quiet intervals (RMS-based minima within a sliding window) to avoid mid-word cuts. Silence-only windows (RMS below threshold) are marked `silent=1` and skipped at inference. Each window yields a JSON MOSS transcript with `[start][end][speaker] text` segments; raw model output is persisted for evidence review.

On Android 10+, any non-Latin script returned by the model is romanized for display using local ICU transforms. Originals remain accessible for evidence comparison.

### 3.3 Speaker Diarization

MOSS-Transcribe-Diarize emits anonymous per-window speaker tags (S01, S02, ...). The pipeline preserves these verbatim but scopes them: exported JSON includes `speaker` and `speakerScope` (`W<window>:S01`) making clear that, e.g., `S01` in window 4 is not necessarily the same person as `S01` in window 7. We do not attempt cross-window speaker identification.

### 3.4 Notes and Task Extraction

**Qwen invocation.** The Qwen model uses a JSON grammar (`GBNF`) so it returns strictly-valid JSON. Chain-of-thought is disabled via the chat template's `enable_thinking=false`. Context is 3,072 tokens with up to 1,024 generated tokens; long transcripts are broken into token-budgeted chunks that each retain their segment IDs. Weights remain memory-mapped, CPU repacking is disabled, and inference runs on 4 threads.

**Prompt template.** A strict prompt (full text in `Pipeline.prompt()`) tells the model to:
- Return JSON with `notes` and `tasks` arrays
- Use verbatim `quote` strings from the source
- Set `due_phrase` to the verbatim date wording; convert complete explicit dates to `DD-MM-YYYY` in `due_date`
- Never invent dates, titles, or facts

**Evidence validation.** `Pipeline.validate()`:
1. Rejects any quote longer than 300 characters
2. Rejects any quote that does not appear verbatim in the cited source segment
3. Rejects `due_date` values that are ambiguous given the source (e.g., day/month order)
4. Replaces unsupported model-provided dates with the source-quote, forcing human review
5. Normalizes clock variants (`"five P M"` → `17:00`, `5:00 PM` → `17:00`, etc.) before grounding checks

A rule-based fallback (`Extraction.scan()`) also produces tasks from sentences containing deadline cues (`assignment|quiz|deadline|...`, Urdu equivalents). When Qwen returns no usable tasks, these fallback tasks fill the gap; when Qwen *does* return tasks, the deduper (§3.5) merges them.

### 3.5 Bilingual Clause Splitting

Code-switched sentences of the form

> "Kal tak assignment jama karva de, next Friday ko quiz hoga laazmi."

describe **two distinct events** (an assignment due tomorrow, a quiz next Friday) without an explicit "and". A naïve `dates.size() > 1` branch produces three tasks (two splits of "assignment" plus the English "Assignment is due tomorrow" task).

`Extraction.clauses()` solves this with a two-stage splitter: the first stage cuts on `and|aur` followed by an event keyword; the second stage cuts on `, ` followed by a relative-day prefix (`kal|parso|aaj|next|tomorrow|today`) plus an event keyword, preserving each event with its own date.

### 3.6 Task Deduplication

`EventDuplicates` clusters tasks by `taskkey`. Tasks sharing a key collapse into one; the most complete one (e.g., explicit date override) wins. Cross-kind duplicates of the *same* date stay separate (a quiz on Dec 3 is not the same event as an assignment on Dec 3). Reviewed tasks survive duplicate drafts that the model produces later.

### 3.7 Date Rules

`DateRules` handles:
- Explicit dates in `DD-MM-YYYY`, `DD/MM/YYYY`, `Month D, YYYY`, "Month D" (year inferred), "Month D YYYY", "Dec twenty first 2027"
- Spoken ordinal forms, "Feb nineteen", "March 4", "three December twenty twenty six"
- Relative dates (`tomorrow`, `next Friday`, `kal`, `پرسوں`) → marked `ambiguous` with two candidate dates for the teacher to choose
- Ambiguous numeric formats (`04/05/2027`) → two candidate dates
- Clock normalization (`5 PM`, `five P M`, `17:00`) → `HH:MM`
- Reminder offsets in timezone-aware absolute instants

### 3.8 Reminders and Alarms

Approved tasks schedule an `AlarmManager.RTC_WAKEUP` alarm at the absolute timestamp computed from `date × time × timezone × offset`. A `reminder` row, an `outbox` row, and a deterministic `PendingIntent` URI make reconciliation idempotent across reboots and app relaunches. Cancel paths use the same deterministic URI to avoid orphan alarms.

Permissions (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`) are requested at the point of need. Denial sets the reminder state to `blocked_permission` rather than silently dropping.

### 3.9 Classroom / Gmail Integration

Google Identity Services `AuthorizationClient` is used directly on the phone (Android `arm64-v8a` debug OAuth client). Tokens are short-lived, never written to disk. Classroom courses and rosters are read into local state. Email drafts are stored locally and reviewed before queueing; queued jobs are persisted in a separate `phone-mail.db` so a network outage doesn't lose work.

Draft content is gated: `ClassroomClient.content()` refuses to share if any *stale* or *conflicted* task remains in `date_drafts`. Unconfirmed fresh drafts are silently excluded from the export payload — the teacher can share the verified notes without being forced to decide on every tentative deadline.

### 3.10 Export

Three formats are emitted from the same approved state:

- MarkDown (readable, suitable for course page posts)
- JSON (machine-readable, includes evidence chains)
- iCalendar `.ics` (for calendar import)

Exports are served through a read-only `ContentProvider` so the receiving app never gets write access.

---

## 4. Testing and Evaluation

### 4.1 Test Environment

- Device: Infinix Hot 10 (X682C), arm64-v8a, Android 11
- RAM: 4 GB (MoSS/Qwen loaded sequentially)
- JDK: Eclipse Adoptium jdk-17.0.21.9
- Gradle: 9.x with AGP 8.x
- Android target SDK 36
- NDK 27.1.12297006, CMake 3.22.1

### 4.2 Test Summary

| Suite | Framework | Tests | Result |
|---|---|---|---|
| `tests/test_schema.py` | Python unittest + SQLite | 5 | 5/5 ✅ |
| `tests/LogicTest.java` | Plain Java, JDK 17 | 54 assertions | all pass ✅ |
| `tests/BoundaryTest.java` | Plain Java, JDK 17 | boundary cases | all pass ✅ |
| `tests/ModelFilesTest.java` | Plain Java, JDK 17 | model integrity | all pass ✅ |
| `app/src/androidTest` | InstrumentationTestRunner | **51** | **51/51 ✅** |
| Android Lint | gradle lint | n/a | 0 errors, 23 warnings ✅ |
| Test APK build | gradle assembleDebugAndroidTest | n/a | compiles ✅ |


### 4.3 SQLite Tests (`test_schema.py`)

Five individual tests cover DDL correctness against the live `Db.java` source:

1. `test_v1_migration_preserves_transcript` — schema v1 → current adds columns without dropping data
2. `test_v2_class_migration_preserves_saved_lecture` — classroom columns added without losing notes
3. `test_checkpoint_unique` — `(lecture, revision, idx, engine)` is unique
4. `test_deletion_keeps_cancellation_intent` — cascade deletes `window`/`part`/`task` but preserves `reminder` and `outbox` so cancellation can still fire
5. `test_unit_result_and_checkpoint_atomic` — segment insert + window update roll back as one transaction

### 4.4 Pure-Java Suites

- **`LogicTest.java`** — 54 assertions covering date parsing (English, Roman Urdu, Urdu script, mixed formats), clause splitting, task-key deduplication, ICS escaping and UTF-8 folding, silence detection, audio-window continuity.
- **`BoundaryTest.java`** — partial-frame audio (1, 1599, 1600, 1601, 31999, 32000, ... samples), Unicode folding including surrogate pairs, leap-day calendar events, ICS title injection attempts.
- **`ModelFilesTest.java`** — partial download rejection, corrupt download rejection, cancellation mid-hash, content preservation of the previous model on failed validation.

### 4.5 On-Device Instrumentation Tests

51 tests across 9 classes run against a real Infinix device using `am instrument -w -r`:

| Class | Tests | Coverage |
|---|---|---|
| BackgroundJobsTest | 1 | JobScheduler persistence across Home + completion notification |
| BackgroundRecordingTest | 1 | Microphone foreground service keeps capturing after minimize |
| DateDraftTest | 1 | Every date draft has source; repeated scans are stable |
| EmailDraftTest | 7 | Source-grounded email, id integrity, cache invalidation, stale edits |
| EmailGenerationSmokeTest | 4 | Native Qwen produces grounded output for several fixtures |
| LoadingUiTest | 1 | Loading indicator lifecycle |
| PhoneMailTest | 7 | Draft routing, account isolation, idempotency, uncertain-send never re-queued |
| RomanUrduTest | 3 | Roman-Urdu display path, mixed script preservation |
| WorkflowTest | 26 | Task merging, approval/edit workflow, native MOSS/Qwen inference, model-import integrity, Classroom export gate, evidence validation, alarm outbox replacement |


All 51 passed in a clean run on the device. Total wall time ≈ 10 min for the full suite (dominated by 4-5 real Qwen inferences at 60-90 s each).

### 4.6 Static Analysis

Android Lint (via `gradle :app:lintDebug`) reports **0 errors and 23 warnings**. Warnings are stylistic and version-related (deprecated APIs, dependency versions, target SDK), not correctness issues.

### 4.7 Performance

For the saved bilingual benchmark clip (28.26 s of 16 kHz mono PCM):

| Stage | Wall time |
|---|---|
| MOSS load | ~3.8 s |
| MOSS inference (full clip) | ~251.9 s (≈8.9× realtime) |
| Qwen load | ~3-5 s |
| Qwen extraction (single chunk, 3072 ctx, 1024 tokens) | ~96-100 s |

The transcription rate is the bottleneck for long lectures; one phone hour of lecture ≈ 9 hours transcription. This is a real limitation, documented in the README as functional rather than accuracy benchmarking. Repacking weights for NEON is disabled to avoid an extra model-sized allocation.

### 4.8 Known Limitations

- ASR quality on very low-SNR recordings depends on microphone placement; we do not implement neural noise reduction.
- Speaker diarization is window-localm, not cross-lecture identification.
- Qwen occasionally returns zero tasks for short bilingual content; the rule-based fallback fills the gap.
- Task detection is a heuristic + model pipeline, not a validated information extraction system. Some announcements will be missed, some non-announcements may be flagged.
- Evidence verification is **literal grounding**, not semantic correctness. A model date that does not literally appear (or normalize from) the source is rejected — but a model can still produce a wrong summary whose quoted text does appear.
- Notifications can be delayed by Android/XOS battery optimizations; force-stop disables alarms until next launch.

---

## 5. Related Work

- **Whisper / whisper.cpp** — dominant open ASR baseline. We abandoned it because the English-only models mis-transcribed Roman Urdu and Urdu script in our recordings.
- **MOSS** (Moonshot AI) — code-switched Urdu-English ASR with diarization, the active engine.
- **llama.cpp** — GGUF inference for Qwen-3.5-2B, the active LLM.
- **Google Classroom, Gmail, Drive APIs** — used directly from the phone for sharing and roster access.

---

## 6. Conclusion

ClassEcho demonstrates that a privacy-respecting, fully offline classroom assistant is feasible on budget Android hardware if care is taken at three layers: (1) model choice (code-switched ASR + small instruction-tuned LLM), (2) engineering (sequential model loading, isolated JNI, memory-mapped weights, SQLite checkpoints), and (3) interface (explicit review gates, evidence-grounded extraction, deterministic alarms). A 51-test on-device suite, five SQLite tests, and three pure-Java suites all passing on the Infinix Hot 10 provide reproducible evidence that the system behaves as designed.

Future work includes cross-lecture speaker identification, incremental ASR to reduce the 9× realtime gap, and a confidence score on each draft so teachers can prioritize review.

---

## 7. Reproducibility

- Source: github.com/faruuu-19/classecho (commit hash)
- APK site: https://classecho-download.vercel.app
- SHA-256 of distributed APK: `d3363d0f68c0df5c72e7aeb0df82a5abd763dca1b6193f82c012d116a26bf6e3`
- Build command: `.\gradlew.bat :app:assembleDebug`
- Test command (device required): `python scripts/test_active_phone.py` and `adb shell am instrument -w -r org.classecho.app.test/android.test.InstrumentationTestRunner`

---

## References

[1] Moonshot AI, "MOSS: an open-source code-switched exceptional speech recognition model," GGUF Q4_K quantization, https://github.com/...
[2] Qwen team, "Qwen3.5-2B-Instruct (Unsloth GGUF)," quantized to Q4_K_M.
[3] G. Gerganov et al., "llama.cpp," GitHub, https://github.com/ggerganov/llama.cpp
[4] Android Developers, "Schedule alarms", "Foreground services", "JobScheduler," https://developer.android.com
[5] Google, "Identity Services: AuthorizationClient," https://developers.google.com/identity
