# ClassEcho Edge-AI Performance Evaluation — Device Campaign

**Scope.** The complete requested performance campaign: sixteen latency IDs (L01–L16), eight inference-memory IDs (M01–M08), and three memory-bandwidth IDs (B01–B03), measured on the physical target phone. Values in this report come from `suite/results/all_events.csv` and `suite/results/bandwidth.csv`, generated from retained device JSONL—not prior campaign values.

## Executive results

- MOSS transcription of **30 s** at four threads: **232.553 s**, real-time factor **7.752**.
- The one-run two-thread comparison: **234.053 s**. Four threads was **0.64% faster** in this comparison, not evidence for a universal scaling law.
- Qwen notes and deadline extraction (one combined model call): **170.295 s**; complete email draft generation: **103.893 s**.
- Three sequential full pipelines: **400.271 s / 406.972 s / 410.477 s** (mean **405.907 s**, sample SD **5.185 s**, CV **1.28%**, n=3).

These are latency and memory-engineering measurements, **not transcription-accuracy, groundedness-quality, real-time, thermal-control, battery, or beta-deployment claims**.

## 1. Test environment and isolated execution

- **Physical device:** Infinix X682C (Infinix Hot 10); MediaTek MT6768; CPU ABI `arm64-v8a`.
- **OS:** Android 10. The earlier functional-test report describes a separate earlier test campaign; it is not silently reused here.
- **Phone identity:** ADB serial is retained in the local manifest; benchmarks used USB/app_process rather than an emulator.
- **No application installation or network dependency:** the harness invokes the APK DEX through `app_process`, explicitly loading the exact ARM64 native libraries extracted from its APK. It does not read/write the app database, send email, download models, or call any online inference API.
- **CPU-only engine configuration:** MOSS `MTD_DEVICE=cpu`; Qwen llama.cpp `n_gpu_layers=0`, mmap load mode, and four inference threads.
- **No performance approval interval:** each monotonic device timer starts and ends inside the already-running device invocation. Prep/pulls/command waits are outside the operation timers.

### Fixed evidence inputs

| Asset | Bytes | SHA-256 |
|---|---:|---|
| 60-second mono signed 16-bit little-endian 16 kHz PCM | 1,920,000 | d90f890974e39726f5843340526bd54c205599354d34f16623aa68af0da810cd |
| asr: `moss-transcribe-q4_k.gguf` | 535,272,448 | `ac22065a8f9ad10416262a950e9e87e4e6b51ef90e07a42a1a62cb718a12623b` |
| llm: `Qwen3.5-2B-Q4_K_M.gguf` | 1,280,835,840 | `aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223` |

MOSS produces seven segments from the 30-second saved transcript. Later dedicated Qwen and memory operations use that exact transcript, with its SHA-256 recorded in case provenance. The email case uses the application's existing stack-description transcript plus January 13, 2027 deadline/event fixture, exercising grounded summary and event generation. No mocks replace model inference.

## 2. Instrumentation and metric definitions

### Latency

- `System.nanoTime()` surrounds each actual device operation in `EdgePerformance.java`.
- Qwen total wall time includes each Java/native call including validation. Per-generation `totalGenerationMs` tracks native input tokenization, context creation, decode, and sampling.
- Time to first token (TTFT) starts before tokenization and ends after the first sampling operation; it does **not** include model load. Input/output token counters describe the latest generation; session counters accumulate completed native generation calls since model open.
- Native llama `t_p_eval_ms` and `t_eval_ms` were **zero in the observed Qwen events**, so those two sub-timers and derived `tokensPerSecond` are not used. They are retained as zero/unsupported raw engine telemetry. No numerical generation-time split is fabricated.
- L16 starts before audio preparation and ends after Qwen unload. Its inner `*_STEP` rows are diagnostics only—not additional latency sums.

### Memory

- Process RSS comes from `/proc/self/status`; native heap from Android `Debug.getNativeHeapAllocatedSize()`; system `MemAvailable` from `/proc/meminfo`. These are different measures and cannot replace one another.
- A one-second in-process daemon sampler records a time series in `memory-<pid>.jsonl`. `peak_rss_bytes` and `peak_native_heap_bytes` are **observed periodic maxima**, possibly also updated at explicit metric emission; not guaranteed instantaneous peaks. Android native-heap values may track reserved/accounted memory differently from RSS; resident memory is the report's main lifecycle comparison.
- M01/M02/M03/M04 are snapshots at baseline, after MOSS load, after MOSS inference, and after MOSS unload. M05/M06/M07 do the same for Qwen. M08 is the **post-pipeline state following each completed pipeline**, not a high-water mark.

### Bandwidth

- Two native 64-bit element buffers each contain 128 MiB. B01 sequential read counts 128 MiB/iteration; B02 fill counts 128 MiB/iteration; B03 copy counts 256 MiB/iteration accounting for both read and write.
- Three C++ `steady_clock` iterations per operation run in order in a single invocation; decimal **GB/s = counted bytes / elapsed ms / 1,000,000**. A volatile checksum discourages dead-code elimination; raw checksum output is retained.

### Shared L12/L13 convention (critical)

L12 is the combined notes-and-deadline operation. L13 is an explicit reference to that **same operation**, with `additive=false` and `measured_operation=L12`. Deadline extraction is not generated a second time. Summing L12 and L13 would double-count one model call; their slightly different recorded elapsed fields include the local event-emission boundary and should not be treated as independent samples.

## 3. Measurements

### 3.1 MOSS duration scaling

| Case | ID | Audio seconds | Requested threads | Wall time ms | Wall time s | RTF (wall/audio) | Parsed segments | Post-inference RSS MiB |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| L03-moss-05 | L03 | 5 | 4 | 73547.151 | 73.547 | 14.709 | 1 | 778.86 |
| L04-moss-10 | L04 | 10 | 4 | 95622.925 | 95.623 | 9.562 | 4 | 780.75 |
| L09-moss-15 | L09 | 15 | 4 | 115450.711 | 115.451 | 7.697 | 4 | 781.21 |
| L05-moss-20 | L05 | 20 | 4 | 159181.816 | 159.182 | 7.959 | 6 | 760.34 |
| L06-moss-25 | L06 | 25 | 4 | 202223.147 | 202.223 | 8.089 | 7 | 771.62 |
| L07-moss-30 | L07 | 30 | 4 | 232553.024 | 232.553 | 7.752 | 7 | 772.55 |
| L08-moss-30-threads-2 | L08 | 30 | 2 | 234052.907 | 234.053 | 7.802 | 7 | 772.60 |

![MOSS transcription scaling](graphs/01-moss-scaling.png)

The chart selectively labels the endpoints; every point is shown in the table above. The five-second point includes substantial fixed model/decoder work, so its RTF is not a claimed steady-state throughput. The sub-linear trend here is specific to this fixture and execution configuration. MOSS runtime includes PCM reading/conversion and returned transcript parsing, in addition to model work.

### 3.2 Model lifecycle, combined extraction, email, and pipeline

| ID | Operation | Measured wall time | Observation scope |
|---|---|---:|---|
| L01 | Audio window preparation (60 s input) | 42.533 ms | One run; 3 windows |
| L02 | MOSS load | 723.725 ms | Standalone lifecycle case |
| L10 | MOSS unload | 86.373 ms | Standalone lifecycle case |
| L11 | Qwen load | 4291.032 ms | One run |
| L12 | Qwen notes and deadline extraction | 170.295 s | One combined generation + source validation |
| L13 | Deadline-extraction portion/reference | 170.297 s | **Shared with L12, not additive** |
| L14 | Complete email generation | 103.893 s | 2 model calls, including validation |
| L15 | Qwen unload | 264.217 ms | One run |

| Qwen operation | Generated validation calls | Input tokens | Output tokens | Wall time | TTFT (latest call) | Session native generation time |
|---|---:|---:|---:|---:|---:|---:|
| Notes/deadlines (L12) | 1 | 455 | 284 | 170.295 s | 48.123 s | 170.226 s (same call) |
| Email (L14) | 2 | 451 | 128 | 103.893 s | 26.830 s | 103.845s (both calls) |
| Whole Qwen notes + email session (L12 + L14 only) | 3 | 906 | 412 | 274.188 s | Latest-call only; not an aggregate TTFT | 274.072 s |

Session totals are cumulative since Qwen open, so the email-only token and native-time values above are calculated from the L14 totals minus the L13 notes snapshot. L15 is excluded. Latest-call TTFT is not a multi-call aggregate. No false tokens/s figure is substituted for the unsupported llama decode timer.

| Pipeline repetition | L16 full operation s | Inner MOSS transcription s | Inner Qwen notes s | M08 post-pipeline RSS MiB |
|---:|---:|---:|---:|---:|
| 1 | 400.271 | 228.120 | 169.831 | 70.64 |
| 2 | 406.972 | 230.647 | 172.830 | 43.21 |
| 3 | 410.477 | 232.600 | 169.637 | 38.27 |

![Three sequential pipeline measurements](graphs/04-pipeline-repeatability.png)

Each of the three repetitions prepares audio, loads/transcribes/unloads MOSS, and loads/generates/unloads Qwen sequentially. The final model is closed before the M08 snapshot. It is a core local inference pipeline without application database, UI, notifications, recordings, Gmail/Drive/Classroom transport, or email generation. It is therefore not a claim about every possible user workflow.

### 3.3 MOSS and Qwen inference memory (M01–M07)

| ID | Lifecycle snapshot | RSS MiB | RSS delta from baseline MiB | Native heap MiB | System MemAvailable MiB |
|---|---|---:|---:|---:|---:|
| M01 | baseline | 87.46 | +0.00 | 2.49 | 3162.14 |
| M02 | moss_loaded | 601.79 | +514.34 | 523.21 | 2646.57 |
| M03 | moss_inference | 772.53 | +685.07 | 723.29 | 2469.98 |
| M04 | moss_unloaded | 92.29 | +4.83 | 10.02 | 3150.34 |
| M05 | qwen_loaded | 1365.01 | +1277.55 | 70.71 | 3089.41 |
| M06 | qwen_inference | 1362.54 | +1275.08 | 73.97 | 3080.22 |
| M07 | qwen_unloaded | 94.70 | +7.24 | 15.83 | 3138.89 |

![Memory lifecycle](graphs/02-memory-lifecycle.png)

The snapshots distinguish model residency from inference and unloading. Memory-map file-backed weights and page-cache behavior can affect RSS across separate cases, so one should not interpret each RSS subtraction as a leak or as private heap alone. Exact per-observation native-heap and observed-maximum fields remain in the CSV.

### 3.4 Sequential bandwidth (B01–B03)

| ID | Operation | Iteration 1 GB/s | Iteration 2 GB/s | Iteration 3 GB/s | Mean GB/s | Sample SD GB/s | Counted bytes per iteration |
|---|---|---:|---:|---:|---:|---:|---:|
| B01 | sequential_read | 9.632 | 9.709 | 9.745 | 9.695 | 0.058 | 134,217,728 |
| B02 | sequential_fill | 12.355 | 12.391 | 12.368 | 12.371 | 0.018 | 134,217,728 |
| B03 | sequential_copy_read_plus_write | 11.080 | 11.143 | 11.157 | 11.126 | 0.041 | 268,435,456 |

![Memory bandwidth iterations](graphs/03-memory-bandwidth.png)

The bars show arithmetic means; the three actual iteration points are overlaid. These are single-process native memory microbenchmarks—not official silicon peak ratings, another process's achievable bandwidth during model inference, or model tokens/s.

## 4. Replication, completeness, and interpretation limits

1. Each of 13 case groups selected exactly the needed engine/lifecycle workflow, completed on the phone, returned zero, emitted `BENCHMARK_SUCCESS`, contained every expected ID, and pulled its evidence file successfully. There are 27 named requested targets; L13 shares one call with L12, and L16/M08 each have three sequential observations.
2. Standalone MOSS load/unload values use the dedicated L02/L10 case. Incidental load/unload records are retained as auxiliary rows in `all_events_including_auxiliary.csv`; they are not silently interchanged with primary standalone lifecycle observations or target-duration measurements.
3. The 60-second fixture supplies the allowed interval through `Asr.run`, not hand-tuned native model loops. All benchmark transformations support the same actual MOSS/Qwen model loading/generation and grounded-validation code as the application.
4. Most latency scenarios have **one observation**, not a statistically representative mean. Three full pipelines show variation under sustained sequential work, but device thermals, power policy, background work and memory state were not controlled as a full designed experiment.
5. This execution was not app-installed, so it measures the shared actual inference paths independently of app storage and UI—not the latency of every UI-rendered application workflow.
6. Memory sampling is approximately once per second; single-second or faster bandwidth changes can be missed. Any corrupt time-series lines are reported by the analysis and the raw originals remain unchanged; no memory point is interpolated.
7. Artifact provenance is per case in `provenance.json`. The harness was rebuilt once for 20-second duration validation and once for native-library loading/telemetry corrections. The initial APK hash in `manifest.json` is not proof that every historical attempt used the same DEX bytes. The later Qwen/memory/sequential/bandwidth groups carry the post-rebuild local APK checksum and matching source digests.
8. Five host regression checks passed at the end of host preparation: SQLite, Java compile, logic, model integrity and boundaries. The project's **original recorded 51/51 Android instrumentation run is preserved history; this campaign did not rerun all 51 instrumentation tests**.
9. The isolated raw operations had no command-approval interval inside their timers. Host and device invocation wait time is part of total campaign wall time only, not model latency.

## 5. Corrected harness/build failures (retained, not hidden)

- **CMake compile error:** the bandwidth source path resolved under main/debug instead of the debug source set. The corrected path uses the benchmark module's absolute CMake directory; the JNI symbol was kept as `Java_org_classecho_app_EdgePerformance_bandwidth`.
- **ADB path conversion:** Git Bash rewrote remote absolute paths to host paths; the runner forces `MSYS_NO_PATHCONV=1` and `MSYS2_ARG_CONV_EXCL=*`.
- **Native symbol load failure:** the correct symbol was exported but `System.loadLibrary` did not find the desired native copy. The harness now explicitly loads both absolute staged `.so` paths before calling the JNI.
- **JSONL host parser:** `event.value` is a JSON string, not an existing object. The successful L01 console remains retained with an explicit annotation; the report never calls an early parser failure a model failure.
- **20-second harness validation:** an early filtering condition rejected 20 seconds before MOSS inference. That retained attempt failed validation and ended with a kill after an unhandled exception; L05 attempt 2 is the actual successful 20-second measurement.
- **Qwen email attribution:** the latest-call timer/counters alone do not describe both email summaries and event generation. Session aggregates and whole-operation wall timers were added; L14 subtraction above is derived from those actual recorded aggregates.
- **Engine timer caveat:** actual device Qwen output validated successfully while optional `t_p_eval_ms` and `t_eval_ms` remained zero. Wall timing and native totals are non-zero and preserved separately from these absent sub-timers.
- **Metadata parser:** an early host property parser dropped final characters from getprop keys/values because CR/LF handling assumed a guaranteed LF delimiter. The manifest device map was refreshed with a delimiter-safe parser; this did not alter measured phone operation times.

### Retained directory audit

The following older directories are retained for audit. They do not replace the selected measurements above, and a directory without a state file is not treated as evidence of a device failure:

| Raw directory | Recorded status / audit note |
|---|---|
| L01-prepare-attempt1 | Older retained directory without LOCAL_STATUS.json; not used to infer a failure. Consult original console/status ledger. |
| L02-L10-moss-lifecycle-attempt1 | {'status': 'failed', 'attempt': 1, 'host_seconds': 1.6677711009979248, 'device_returncode': 0, 'missing_ids': ['L02', 'L10'], 'reason': '', 'raw': 'raw/L02-L10-moss-lifecycle-attempt1'} |
| L02-L10-moss-lifecycle-attempt2 | {'status': 'failed', 'attempt': 2, 'host_seconds': 1.6236717700958252, 'device_returncode': 0, 'missing_ids': ['L02', 'L10'], 'reason': '', 'raw': 'raw/L02-L10-moss-lifecycle-attempt2'} |
| L05-moss-20-attempt1 | {'status': 'failed', 'attempt': 1, 'host_seconds': 0.8821847438812256, 'device_returncode': 137, 'missing_ids': ['L05'], 'reason': '', 'raw': 'raw/L05-moss-20-attempt1'} |
| M01-M07-inference-attempt1 | Older retained directory without LOCAL_STATUS.json; not used to infer a failure. Consult original console/status ledger. |

The L02/L10 progress file in attempt 2 contains two different PIDs but a console for only the latter; both were therefore rejected rather than cherry-picking one successful event set. Attempt 3 is the sole reported standalone lifecycle value.

## 6. Reproducible local artifacts

| Artifact | What it contains |
|---|---|
| `suite/raw/` | Per-attempt immutable console capture, success/failure event records, memory time series and real MOSS transcript where applicable |
| `suite/status.json` | Final per-case status, raw attempt path, return codes and host durations |
| `suite/manifest.json` | Device, active model hashes, input fixture hash and campaign completeness |
| `suite/results/all_events.csv` | Primary requested target metric fields only; no incidental preparation rows substituted for L01 |
| `suite/results/all_events_including_auxiliary.csv` | All joined device metric fields, including diagnostic pipeline and lifecycle steps, grouped by case/attempt with explicit scope |
| `suite/results/memory_samples.csv` | Parsed one-second RAM time series; corrupt lines are printed rather than silently repaired |
| `suite/results/bandwidth.csv` | Raw three-iteration B01/B02/B03 throughput rows |
| `suite/results/summary.csv` and `summary.json` | Primary-target means/ranges, where observation count permits; auxiliary records are not mixed into target means |
| `suite/results/observed-tables.md` | Human-readable table view containing raw requested event rows |
| `suite/results/coverage.json` | Target presence versus missing IDs (not a substitute for case-pass semantics) |
| `suite/results/per-case-provenance.json` | Binary, fixture, source and reused-transcript hashes |
| `suite/results/raw-evidence-sha256.json` | SHA-256 for every file under `suite/raw/` |
| `suite/results/graphs/*.png` | Generated measured scaling, memory, bandwidth and pipeline-repeatability figures |
| `benchmarks/edge_performance/RUNBOOK.md` | Case map, execution rules and caveats |

Regenerate from repository root:

```sh
python -I benchmarks/edge_performance/analyze_results.py
python -I benchmarks/edge_performance/write_report.py
```

Future rerun: stage the required build with `python -I benchmarks/edge_performance/stage_device.py`, then execute `python -I benchmarks/edge_performance/run_suite.py --resume`. A completed ledger safely skips old cases; choose a new suite location to collect a truly new repeat experiment instead of replacing old evidence.

*This is the complete local device-campaign report. No GitHub push or commit was performed.*
