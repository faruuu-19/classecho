# ClassEcho isolated on-device performance campaign

This campaign measures the physical Infinix X682C over USB. It does **not**
install an APK, open the application, access its database, download models, use
network inference, or send mail. Every latency starts/stops inside an existing
`app_process` invocation on the phone, so host command approval and replay are
not measured intervals. The host invokes each case synchronously; there is no
background inference service.

This script never substitutes pilot or historical numbers for missing observations.
An aborted host launch may leave a local prerequisite directory without a
console or progress file. It is not a measurement. `provenance.json` alone
establishes staging intent, not a native invocation. Completeness still requires
return code zero, all metric IDs, `BENCHMARK_SUCCESS`, and successful file pull.

## Target case ledger

| ID(s) | Case label | Operation |
|---|---|---|
| L01 | L01-prepare | Prepare a fixed 60-second PCM fixture into windows |
| L02, L10 | L02-L10-moss-lifecycle | MOSS load, then unload |
| L03–L07 | L03-moss-05 … L07-moss-30 | 5, 10, 20, 25, 30 seconds, four threads |
| L08 | L08-moss-30-threads-2 | 30 seconds, two threads |
| L09 | L09-moss-15 | 15 seconds, four threads |
| L11–L15 | L11-L15-qwen | Qwen load, notes/deadlines, complete email, unload |
| L16, M08 | L16-M08-sequential | Three consecutive end-to-end 30-second pipelines |
| M01–M07 | M01-M07-inference | Baseline/load/inference/unload snapshots for both engines |
| B01–B03 | B01-B03-bandwidth | Read/fill/copy, three iterations each |

**L12 and L13 are one shared generation, not two calls.** Their elapsed values
are intentionally alike; L13 is flagged `additive=false`. L14 includes both
Qwen summary generation and Qwen event generation, rather than reporting only
the most recent call. Any displayed combined native session metrics cover all
completed calls since model open.

## Build, stage, run, analyze

From `C:\class_echo` (PowerShell or the supplied POSIX shell):

```sh
./gradlew.bat -PclassechoBenchmark :app:assembleDebug --console=plain
python -I benchmarks/edge_performance/stage_device.py
python -I benchmarks/edge_performance/run_suite.py --resume
python -I benchmarks/edge_performance/analyze_results.py
```

A single case (already succeeded cases are safely skipped):

```sh
python -I benchmarks/edge_performance/run_suite.py --resume --case L11-L15-qwen
```

Fixed input: `benchmarks/edge_performance/fixtures/speech.pcm` is raw,
little-endian, signed 16-bit, mono 16 kHz PCM containing exactly 1,920,000
bytes. The models are pinned in `config/active-models.json` and SHA-256 checked
on the device by the staging script. They are linked, not copied or downloaded.

The dedicated Qwen and memory cases need a transcript. The current runner
copies the successful L07 device transcript to the corresponding case locally
and on-device before starting the measured operation. This prerequisite is
outside both Qwen timing and the memory lifecycle. The source, transcript
SHA-256, local APK SHA-256, fixture SHA-256, and benchmark-source digests are
written to `provenance.json` for the case. Transcripts are not annotated labels
for model-quality assessment.

## Completed measurements are never rerun by `--resume`

If a case's ledger record says `passed`, the host runner logs `SKIP <case>` and
leaves its original raw files in place. If the process is restarted, pass the
same `--resume`; without `--resume` the runner builds a new ledger and would be
considered a fresh experiment. Never begin a new experiment directory over old
raw evidence. A rerun is not necessary for the current complete campaign; no
user statement is being interpreted as authorizing a rerun of passed cases.
Any genuine retry of a failed/incomplete attempt gets a new attempt directory,
with the old failures preserved.

The native memory sampler reads `/proc/self/status`,
`Debug.getNativeHeapAllocatedSize()`, and `/proc/meminfo` every second.
Raw metric snapshots also record a sampled maximum. These are **observed
periodic maximums**, not allocator guarantees and not necessarily brief true
peaks. The bandwidth case is too short for reliable periodic peak inference.

## Raw evidence, failures, and provenance

- `suite/raw/<case>-attemptN/console.log`: unmodified console capture.
- `progress.jsonl`: timestamped records with `event.value` a JSON string;
  `METRIC` is a benchmark operation, `BANDWIDTH` is a native iteration object,
  `BENCHMARK_SUCCESS` marks completion of the requested device group.
- `memory-<pid>.jsonl`: in-process samples taken approximately once per second.
- `moss-30.json`: exact raw MOSS output used for later Qwen/memory processing.
- `LOCAL_STATUS.json` and `suite/status.json`: attempted/pass/retained status;
  missing IDs, nonzero returns, and failed harness attempts remain documented.
- `suite/results/`: generated CSVs plus static PNG graphs, summary JSON, and
  SHA-256 hashes of all retained raw files. Generation never fills missing
  values or replaces current cases with earlier pilots/historical runs.

The successful L01 console is explicitly accepted with a documented annotation
because the device succeeded before an early host parser bug. The analysis
uses its console fallback with a `source_file` annotation rather than inventing
lost progress-file timestamps. Its standalone 42.532616 ms observation is the
L01 target. `all_events.csv` contains primary targets only;
`all_events_including_auxiliary.csv` retains preparation diagnostics inside the
three-pipeline run with `scope=auxiliary`, never substituted for that L01.

The APK was rebuilt once for a missing 20-second duration validation condition
(the failed 20-second attempt is retained). Later cases carry their own binary
and source digests. The initial `suite/manifest.json` is campaign provenance,
not evidence that every attempt used the same DEX/APK checksum. It is converted
to `status: complete` only if all 13 ledger groups pass.

No collection/analysis script commits to GitHub. Every chart's raw values are
available via CSV. Charts are one-series plots, not dual-axis renderings; the
multiple memory stages are ordered snapshots and do not imply equal-duration
sampling. Isolated 30-second two-thread/four-thread comparisons do not support
a general thread-scaling conclusion. Three full pipelines provide more honest
evidence about run-to-run variance than the other one-off observations.
