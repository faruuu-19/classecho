# ClassEcho Viva / Test Evidence Sheet

Use this as the visible artifact while defending the project.

## Test numbers (verified 2026-11-29)

| Suite | How to run | Result |
|---|---|---|
| Host Java: logic | `javac -encoding UTF-8 tests/LogicTest.java` then run | All assertions pass |
| Host Java: boundary | `javac -encoding UTF-8 tests/BoundaryTest.java` then run | All assertions pass |
| Host Java: model integrity | `javac -encoding UTF-8 tests/ModelFilesTest.java` then run | All assertions pass |
| Host Python: SQLite | `python -I -m unittest discover -s tests -p "test_*.py" -v` | **5/5 pass** |
| Instrumentation (phone) | `adb shell am instrument -w -r org.classecho.app.test/android.test.InstrumentationTestRunner` | **51/51 pass** |
| Android Lint | `.\gradlew.bat :app:lintDebug` | **0 errors, 23 warnings** |
| APK build | `.\gradlew.bat :app:assembleDebug` | Builds (9.5 MB) |
| Test APK build | `.\gradlew.bat :app:assembleDebugAndroidTest` | Builds |
| Native end-to-end benchmark | `python scripts/test_active_phone.py` | MOSS + Qwen ran offline on device |


Stored evidence:
- `build/phone-test-3fixes.txt` — `OK (51 tests)` final clean run
- `build/phone-test-final.txt` — same final clean run
- `app/build/reports/lint-results-debug.html` — lint report


## Evaluator demo checklist

| Demonstration | Expected behavior |
|---|---|
| Download APK from https://classecho-download.vercel.app | Fresh install works |
| Open on phone, Wi-Fi on | Downloads MOSS + Qwen, verifies SHA-256 |
| Turn laptop hotspot off | Offline transcription + analysis still work |
| Record short bilingual lecture | Transcript, notes, deadline drafts appear |
| Try to send unreviewed dates | App blocks Classroom export |
| Approve a deadline | Local reminder scheduled |
| Reopen lecture after edit | Drafts refresh, approved reminders preserved |
| 5–10 second silent clip | Marked silent; no inference window |
| Pause / resume | Same lecture, new PCM part |
| Deny notification permission | Reminder flagged `blocked_permission`, not hidden |
| Restart phone | Future reminders rearmed on next launch |


## Recommended talking points

1. **"Offline is a system property, not just a model being present."**
   Native libraries, model files, recording, inference, SQLite, alarms, and UI all live on the phone. Internet is only needed for first-time setup and optional Google features.

2. **"Generated output is evidence gated."**
   Qwen produces drafts; `Pipeline.validate()` rejects fabricated or ungrounded quotes. Export and reminders require explicit teacher action.

3. **"Recovery is deliberate."**
   Per-window transcription commits and per-chunk analysis units let an interrupted pipeline resume without redoing completed work. Audio is preserved unless explicitly deleted.

4. **"We tested on the target device, not only on a desktop JVM."**
   Native MOSS and Qwen inference ran inside instrumentation tests on the Infinix Hot 10.

5. **"We know the boundaries."**
   Slow transcription, heuristic deadline detection, approximate Roman-Urdu display, and Android background scheduling limits are documented — not hidden.


## Questions likely to be hard (with honest answers)

**Q: Does it work on every lecture?**
A: No. Speech recognition and extraction quality vary with audio quality, speech speed, accents, and code switching. The teacher review step is required.

**Q: Can it summarize a full one-hour lecture quickly?**
A: Not yet. The tested model is slow on the target CPU. We measured a short phone clip and use checkpoints to preserve partial progress.

**Q: Are speakers identified by name?**
A: No. `S01` and `S02` are anonymous labels local to a window.

**Q: Is Urdu translation supported?**
A: The display path romanizes Urdu script for convenience; it does not translate. Original text is retained.

**Q: Are tasks guaranteed correct?**
A: No. Literal grounding reduces fabrication, but does not prove semantic correctness.

**Q: What is newly implemented vs libraries used?**
A: Application architecture, recorder, pipeline, SQLite schema/migrations, grounding, date rules, review UI, reminders, encrypted token handling, exports, tests, and integration are ours. MOSS, llama.cpp, Qwen, Android and Google APIs are used as third-party components.


## Files to keep private

Do not commit:
- `local.properties`
- `server/.env`
- `encryption.key`
- `models/` and `*.gguf`
- `build/`, `.gradle/`, `.cxx/`
- `.emulator/`


## Repository + submission hygiene

1. Do not commit model files. Use `config/active-models.json` and `scripts/download_active_models.py`.
2. Keep the old ChatGPT-hosted download host separate from the Vercel site.
3. Use a release signing key for public distribution; debug APK is for evaluation only.
