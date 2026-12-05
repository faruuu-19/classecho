"""Write the final device campaign report from validated raw observations.

Usage (after the full suite): python -I benchmarks/edge_performance/write_report.py
No fabricated or fallback measurements. Fails when any target/case is absent.
"""
from pathlib import Path
import csv, json, statistics, ast
ROOT=Path(__file__).resolve().parents[2]
BASE=ROOT/'benchmarks/edge_performance/suite'
OUT=BASE/'results'
TARGETS=['L'+str(i).zfill(2) for i in range(1,17)]+['M'+str(i).zfill(2) for i in range(1,9)]+['B'+str(i).zfill(2) for i in range(1,4)]
DURATION_CASES=['L03-moss-05','L04-moss-10','L09-moss-15','L05-moss-20','L06-moss-25','L07-moss-30','L08-moss-30-threads-2']
PRIMARY=['L01-prepare','L02-L10-moss-lifecycle']+DURATION_CASES+['L11-L15-qwen','L16-M08-sequential','M01-M07-inference']
MIB=1024*1024

def main():
    status=json.loads((BASE/'status.json').read_text())
    module=ast.parse((ROOT/'benchmarks/edge_performance/run_suite.py').read_text())
    cases=next(node.value for node in module.body if isinstance(node,ast.Assign) and any(isinstance(target,ast.Name) and target.id=='CASES' for target in node.targets))
    expected_cases={case[0] for case in ast.literal_eval(cases)}
    if set(status)!=expected_cases:
        raise SystemExit('Refusing final report; case ledger is not the complete runner ledger: '+str(sorted(expected_cases-set(status))))
    with (OUT/'all_events.csv').open() as f:events=list(csv.DictReader(f))
    with (OUT/'all_events_including_auxiliary.csv').open() as f:diagnostic_events=list(csv.DictReader(f))
    with (OUT/'bandwidth.csv').open() as f:bandwidth=list(csv.DictReader(f))
    with (OUT/'summary.csv').open() as f:summary=list(csv.DictReader(f))
    observations={}
    for case in PRIMARY:
        for id in TARGETS:
            hits=[row for row in events if row['case']==case and row['id']==id]
            if status.get(case,{}).get('missing_ids') or not status[case]['raw']:
                raise SystemExit('No validated raw case for '+case)
            if hits:
                if id in observations:raise SystemExit('Primary target is duplicated across cases: '+id)
                observations[id]=hits
    for id in ['B01','B02','B03']:
        hits=[row for row in bandwidth if row['id']==id]
        if hits:observations[id]=hits
    missing=[id for id in TARGETS if id not in observations]
    if missing:raise SystemExit('Refusing final report; missing measured IDs: '+str(missing))
    manifest=json.loads((BASE/'manifest.json').read_text())
    device=manifest['device']
    models=manifest['models']
    q={id:observations[id][0] for id in ['L11','L12','L13','L14','L15']}
    pipelines=observations['L16']
    if len(pipelines)!=3 or len(observations['M08'])!=3:
        raise SystemExit('Sequential group must contain exactly three L16 and three M08 observations')
    if len(bandwidth)!=9 or any(len(observations[id])!=3 for id in ['B01','B02','B03']):
        raise SystemExit('Bandwidth must contain exactly three observations for each operation')
    pipe_times=[float(row['elapsed_ms'])/1000 for row in pipelines]
    q14calls=int(q['L14']['sessionCalls'])-int(q['L13']['sessionCalls'])
    q14input=int(q['L14']['sessionInputTokens'])-int(q['L13']['sessionInputTokens'])
    q14output=int(q['L14']['sessionOutputTokens'])-int(q['L13']['sessionOutputTokens'])
    q14native=float(q['L14']['sessionTotalGenerationMs'])-float(q['L13']['sessionTotalGenerationMs'])
    dt={row['case']:row for case in DURATION_CASES for row in events if row['case']==case and row['id'].startswith('L') and row['id'] in ['L03','L04','L05','L06','L07','L08','L09']}
    # Explicitly distinguish the distinct default MOSS lifecycle from incidental loads.
    standalone_moss={row['id']:row for row in events if row['case']=='L02-L10-moss-lifecycle'}
    failures=[]
    for folder in sorted((BASE/'raw').iterdir()):
        path=folder/'LOCAL_STATUS.json'
        if path.is_file():
            item=json.loads(path.read_text())
            if item['status']['status']!='passed':failures.append((folder.name,str(item['status'])))
        else:
            failures.append((folder.name,'Older retained directory without LOCAL_STATUS.json; not used to infer a failure. Consult original console/status ledger.'))
    text=['# ClassEcho Edge-AI Performance Evaluation — Device Campaign','',
          '**Scope.** The complete requested performance campaign: sixteen latency IDs (L01–L16), eight inference-memory IDs (M01–M08), and three memory-bandwidth IDs (B01–B03), measured on the physical target phone. Values in this report come from `suite/results/all_events.csv` and `suite/results/bandwidth.csv`, generated from retained device JSONL—not prior campaign values.',
          '', '## Executive results', '',
          f'- MOSS transcription of **30 s** at four threads: **{float(dt["L07-moss-30"]["elapsed_ms"])/1000:.3f} s**, real-time factor **{float(dt["L07-moss-30"]["real_time_factor"]):.3f}**.',
          f'- The one-run two-thread comparison: **{float(dt["L08-moss-30-threads-2"]["elapsed_ms"])/1000:.3f} s**. Four threads was **{(float(dt["L08-moss-30-threads-2"]["elapsed_ms"])/float(dt["L07-moss-30"]["elapsed_ms"])-1)*100:.2f}% faster** in this comparison, not evidence for a universal scaling law.',
          f'- Qwen notes and deadline extraction (one combined model call): **{float(q["L12"]["elapsed_ms"])/1000:.3f} s**; complete email draft generation: **{float(q["L14"]["elapsed_ms"])/1000:.3f} s**.',
          f'- Three sequential full pipelines: **{" / ".join(f"{t:.3f} s" for t in pipe_times)}** (mean **{statistics.fmean(pipe_times):.3f} s**, sample SD **{statistics.stdev(pipe_times):.3f} s**, CV **{statistics.stdev(pipe_times)/statistics.fmean(pipe_times)*100:.2f}%**, n=3).',
          '', 'These are latency and memory-engineering measurements, **not transcription-accuracy, groundedness-quality, real-time, thermal-control, battery, or beta-deployment claims**.', '',
          '## 1. Test environment and isolated execution', '',
          f'- **Physical device:** {device.get("ro.product.model")} (Infinix Hot 10); MediaTek {device.get("ro.vendor.mediatek.platform")}; CPU ABI `{device.get("ro.product.cpu.abi")}`.',
          f'- **OS:** Android {device.get("ro.build.version.release")}. The earlier functional-test report describes a separate earlier test campaign; it is not silently reused here.',
          '- **Phone identity:** ADB serial is retained in the local manifest; benchmarks used USB/app_process rather than an emulator.',
          '- **No application installation or network dependency:** the harness invokes the APK DEX through `app_process`, explicitly loading the exact ARM64 native libraries extracted from its APK. It does not read/write the app database, send email, download models, or call any online inference API.',
          '- **CPU-only engine configuration:** MOSS `MTD_DEVICE=cpu`; Qwen llama.cpp `n_gpu_layers=0`, mmap load mode, and four inference threads.',
          '- **No performance approval interval:** each monotonic device timer starts and ends inside the already-running device invocation. Prep/pulls/command waits are outside the operation timers.',
          '', '### Fixed evidence inputs', '',
          '| Asset | Bytes | SHA-256 |', '|---|---:|---|',
          '| 60-second mono signed 16-bit little-endian 16 kHz PCM | 1,920,000 | '+manifest['fixture_sha256']+' |']
    for name,row in models.items():text.append(f'| {name}: `{row["filename"]}` | {row["bytes"]:,} | `{row["sha256"]}` |')
    text+=['',
           'MOSS produces seven segments from the 30-second saved transcript. Later dedicated Qwen and memory operations use that exact transcript, with its SHA-256 recorded in case provenance. The email case uses the application\'s existing stack-description transcript plus January 13, 2027 deadline/event fixture, exercising grounded summary and event generation. No mocks replace model inference.',
           '', '## 2. Instrumentation and metric definitions', '',
           '### Latency', '',
           '- `System.nanoTime()` surrounds each actual device operation in `EdgePerformance.java`.',
           '- Qwen total wall time includes each Java/native call including validation. Per-generation `totalGenerationMs` tracks native input tokenization, context creation, decode, and sampling.',
           '- Time to first token (TTFT) starts before tokenization and ends after the first sampling operation; it does **not** include model load. Input/output token counters describe the latest generation; session counters accumulate completed native generation calls since model open.',
           '- Native llama `t_p_eval_ms` and `t_eval_ms` were **zero in the observed Qwen events**, so those two sub-timers and derived `tokensPerSecond` are not used. They are retained as zero/unsupported raw engine telemetry. No numerical generation-time split is fabricated.',
           '- L16 starts before audio preparation and ends after Qwen unload. Its inner `*_STEP` rows are diagnostics only—not additional latency sums.',
           '', '### Memory', '',
           '- Process RSS comes from `/proc/self/status`; native heap from Android `Debug.getNativeHeapAllocatedSize()`; system `MemAvailable` from `/proc/meminfo`. These are different measures and cannot replace one another.',
           '- A one-second in-process daemon sampler records a time series in `memory-<pid>.jsonl`. `peak_rss_bytes` and `peak_native_heap_bytes` are **observed periodic maxima**, possibly also updated at explicit metric emission; not guaranteed instantaneous peaks. Android native-heap values may track reserved/accounted memory differently from RSS; resident memory is the report\'s main lifecycle comparison.',
           '- M01/M02/M03/M04 are snapshots at baseline, after MOSS load, after MOSS inference, and after MOSS unload. M05/M06/M07 do the same for Qwen. M08 is the **post-pipeline state following each completed pipeline**, not a high-water mark.',
           '', '### Bandwidth', '',
           '- Two native 64-bit element buffers each contain 128 MiB. B01 sequential read counts 128 MiB/iteration; B02 fill counts 128 MiB/iteration; B03 copy counts 256 MiB/iteration accounting for both read and write.',
           '- Three C++ `steady_clock` iterations per operation run in order in a single invocation; decimal **GB/s = counted bytes / elapsed ms / 1,000,000**. A volatile checksum discourages dead-code elimination; raw checksum output is retained.',
           '', '### Shared L12/L13 convention (critical)', '',
           'L12 is the combined notes-and-deadline operation. L13 is an explicit reference to that **same operation**, with `additive=false` and `measured_operation=L12`. Deadline extraction is not generated a second time. Summing L12 and L13 would double-count one model call; their slightly different recorded elapsed fields include the local event-emission boundary and should not be treated as independent samples.', '',
           '## 3. Measurements', '',
           '### 3.1 MOSS duration scaling', '',
           '| Case | ID | Audio seconds | Requested threads | Wall time ms | Wall time s | RTF (wall/audio) | Parsed segments | Post-inference RSS MiB |',
           '|---|---|---:|---:|---:|---:|---:|---:|---:|']
    for case,row in dt.items():text.append(f'| {case} | {row["id"]} | {row["audio_seconds"]} | {row["requested_threads"]} | {float(row["elapsed_ms"]):.3f} | {float(row["elapsed_ms"])/1000:.3f} | {float(row["real_time_factor"]):.3f} | {row["segments"]} | {int(row["rss_bytes"])/MIB:.2f} |')
    text+=['',
           '![MOSS transcription scaling](graphs/01-moss-scaling.png)', '',
           'The chart selectively labels the endpoints; every point is shown in the table above. The five-second point includes substantial fixed model/decoder work, so its RTF is not a claimed steady-state throughput. The sub-linear trend here is specific to this fixture and execution configuration. MOSS runtime includes PCM reading/conversion and returned transcript parsing, in addition to model work.',
           '', '### 3.2 Model lifecycle, combined extraction, email, and pipeline', '',
           '| ID | Operation | Measured wall time | Observation scope |',
           '|---|---|---:|---|',
           f'| L01 | Audio window preparation (60 s input) | {float(observations["L01"][0]["elapsed_ms"]):.3f} ms | One run; {observations["L01"][0]["window_count"]} windows |',
           f'| L02 | MOSS load | {float(standalone_moss["L02"]["elapsed_ms"]):.3f} ms | Standalone lifecycle case |',
           f'| L10 | MOSS unload | {float(standalone_moss["L10"]["elapsed_ms"]):.3f} ms | Standalone lifecycle case |',
           f'| L11 | Qwen load | {float(q["L11"]["elapsed_ms"]):.3f} ms | One run |',
           f'| L12 | Qwen notes and deadline extraction | {float(q["L12"]["elapsed_ms"])/1000:.3f} s | One combined generation + source validation |',
           f'| L13 | Deadline-extraction portion/reference | {float(q["L13"]["elapsed_ms"])/1000:.3f} s | **Shared with L12, not additive** |',
           f'| L14 | Complete email generation | {float(q["L14"]["elapsed_ms"])/1000:.3f} s | {q14calls} model calls, including validation |',
           f'| L15 | Qwen unload | {float(q["L15"]["elapsed_ms"]):.3f} ms | One run |',
           '', '| Qwen operation | Generated validation calls | Input tokens | Output tokens | Wall time | TTFT (latest call) | Session native generation time |',
           '|---|---:|---:|---:|---:|---:|---:|',
           f'| Notes/deadlines (L12) | {q["L12"]["sessionCalls"]} | {q["L12"]["inputTokens"]} | {q["L12"]["outputTokens"]} | {float(q["L12"]["elapsed_ms"])/1000:.3f} s | {float(q["L12"]["timeToFirstTokenMs"])/1000:.3f} s | {float(q["L12"]["totalGenerationMs"])/1000:.3f} s (same call) |',
           f'| Email (L14) | {q14calls} | {q14input} | {q14output} | {float(q["L14"]["elapsed_ms"])/1000:.3f} s | {float(q["L14"]["timeToFirstTokenMs"])/1000:.3f} s | {q14native/1000:.3f}s (both calls) |',
           f'| Whole Qwen notes + email session (L12 + L14 only) | {q["L14"]["sessionCalls"]} | {q["L14"]["sessionInputTokens"]} | {q["L14"]["sessionOutputTokens"]} | {(float(q["L12"]["elapsed_ms"])+float(q["L14"]["elapsed_ms"]))/1000:.3f} s | Latest-call only; not an aggregate TTFT | {float(q["L14"]["sessionTotalGenerationMs"])/1000:.3f} s |',
           '',
           'Session totals are cumulative since Qwen open, so the email-only token and native-time values above are calculated from the L14 totals minus the L13 notes snapshot. L15 is excluded. Latest-call TTFT is not a multi-call aggregate. No false tokens/s figure is substituted for the unsupported llama decode timer.',
           '', '| Pipeline repetition | L16 full operation s | Inner MOSS transcription s | Inner Qwen notes s | M08 post-pipeline RSS MiB |',
           '|---:|---:|---:|---:|---:|']
    for row in pipelines:
        same=[item for item in diagnostic_events if item['case']=='L16-M08-sequential' and item['repeat']==row['repeat']]
        moss=next(item for item in same if item['id']=='MOSS_TRANSCRIBE_STEP')
        notes=next(item for item in same if item['id']=='QWEN_NOTES_STEP')
        m08=next(item for item in same if item['id']=='M08')
        text.append(f'| {row["repeat"]} | {float(row["elapsed_ms"])/1000:.3f} | {float(moss["elapsed_ms"])/1000:.3f} | {float(notes["elapsed_ms"])/1000:.3f} | {int(m08["rss_bytes"])/MIB:.2f} |')
    text+=['',
           '![Three sequential pipeline measurements](graphs/04-pipeline-repeatability.png)', '',
           'Each of the three repetitions prepares audio, loads/transcribes/unloads MOSS, and loads/generates/unloads Qwen sequentially. The final model is closed before the M08 snapshot. It is a core local inference pipeline without application database, UI, notifications, recordings, Gmail/Drive/Classroom transport, or email generation. It is therefore not a claim about every possible user workflow.',
           '', '### 3.3 MOSS and Qwen inference memory (M01–M07)', '',
           '| ID | Lifecycle snapshot | RSS MiB | RSS delta from baseline MiB | Native heap MiB | System MemAvailable MiB |',
           '|---|---|---:|---:|---:|---:|']
    baseline=int(observations['M01'][0]['rss_bytes'])
    for id in ['M01','M02','M03','M04','M05','M06','M07']:
        row=observations[id][0]
        text.append(f'| {id} | {row["stage"]} | {int(row["rss_bytes"])/MIB:.2f} | {(int(row["rss_bytes"])-baseline)/MIB:+.2f} | {int(row["native_heap_bytes"])/MIB:.2f} | {int(row["available_system_ram_bytes"])/MIB:.2f} |')
    text+=['',
           '![Memory lifecycle](graphs/02-memory-lifecycle.png)', '',
           'The snapshots distinguish model residency from inference and unloading. Memory-map file-backed weights and page-cache behavior can affect RSS across separate cases, so one should not interpret each RSS subtraction as a leak or as private heap alone. Exact per-observation native-heap and observed-maximum fields remain in the CSV.', '',
           '### 3.4 Sequential bandwidth (B01–B03)', '',
           '| ID | Operation | Iteration 1 GB/s | Iteration 2 GB/s | Iteration 3 GB/s | Mean GB/s | Sample SD GB/s | Counted bytes per iteration |',
           '|---|---|---:|---:|---:|---:|---:|---:|']
    for id in ['B01','B02','B03']:
        rows=observations[id];values=[float(row['gbps']) for row in rows];first=rows[0]
        text.append(f'| {id} | {first["operation"]} | {values[0]:.3f} | {values[1]:.3f} | {values[2]:.3f} | {statistics.fmean(values):.3f} | {statistics.stdev(values):.3f} | {int(first["counted_bytes_per_iteration"]):,} |')
    text+=['',
           '![Memory bandwidth iterations](graphs/03-memory-bandwidth.png)', '',
           'The bars show arithmetic means; the three actual iteration points are overlaid. These are single-process native memory microbenchmarks—not official silicon peak ratings, another process\'s achievable bandwidth during model inference, or model tokens/s.',
           '', '## 4. Replication, completeness, and interpretation limits', '',
           '1. Each of 13 case groups selected exactly the needed engine/lifecycle workflow, completed on the phone, returned zero, emitted `BENCHMARK_SUCCESS`, contained every expected ID, and pulled its evidence file successfully. There are 27 named requested targets; L13 shares one call with L12, and L16/M08 each have three sequential observations.',
           '2. Standalone MOSS load/unload values use the dedicated L02/L10 case. Incidental load/unload records are retained as auxiliary rows in `all_events_including_auxiliary.csv`; they are not silently interchanged with primary standalone lifecycle observations or target-duration measurements.',
           '3. The 60-second fixture supplies the allowed interval through `Asr.run`, not hand-tuned native model loops. All benchmark transformations support the same actual MOSS/Qwen model loading/generation and grounded-validation code as the application.',
           '4. Most latency scenarios have **one observation**, not a statistically representative mean. Three full pipelines show variation under sustained sequential work, but device thermals, power policy, background work and memory state were not controlled as a full designed experiment.',
           '5. This execution was not app-installed, so it measures the shared actual inference paths independently of app storage and UI—not the latency of every UI-rendered application workflow.',
           '6. Memory sampling is approximately once per second; single-second or faster bandwidth changes can be missed. Any corrupt time-series lines are reported by the analysis and the raw originals remain unchanged; no memory point is interpolated.',
           '7. Artifact provenance is per case in `provenance.json`. The harness was rebuilt once for 20-second duration validation and once for native-library loading/telemetry corrections. The initial APK hash in `manifest.json` is not proof that every historical attempt used the same DEX bytes. The later Qwen/memory/sequential/bandwidth groups carry the post-rebuild local APK checksum and matching source digests.',
           '8. Five host regression checks passed at the end of host preparation: SQLite, Java compile, logic, model integrity and boundaries. The project\'s **original recorded 51/51 Android instrumentation run is preserved history; this campaign did not rerun all 51 instrumentation tests**.',
           '9. The isolated raw operations had no command-approval interval inside their timers. Host and device invocation wait time is part of total campaign wall time only, not model latency.',
           '', '## 5. Corrected harness/build failures (retained, not hidden)', '',
           '- **CMake compile error:** the bandwidth source path resolved under main/debug instead of the debug source set. The corrected path uses the benchmark module\'s absolute CMake directory; the JNI symbol was kept as `Java_org_classecho_app_EdgePerformance_bandwidth`.',
           '- **ADB path conversion:** Git Bash rewrote remote absolute paths to host paths; the runner forces `MSYS_NO_PATHCONV=1` and `MSYS2_ARG_CONV_EXCL=*`.',
           '- **Native symbol load failure:** the correct symbol was exported but `System.loadLibrary` did not find the desired native copy. The harness now explicitly loads both absolute staged `.so` paths before calling the JNI.',
           '- **JSONL host parser:** `event.value` is a JSON string, not an existing object. The successful L01 console remains retained with an explicit annotation; the report never calls an early parser failure a model failure.',
           '- **20-second harness validation:** an early filtering condition rejected 20 seconds before MOSS inference. That retained attempt failed validation and ended with a kill after an unhandled exception; L05 attempt 2 is the actual successful 20-second measurement.',
           '- **Qwen email attribution:** the latest-call timer/counters alone do not describe both email summaries and event generation. Session aggregates and whole-operation wall timers were added; L14 subtraction above is derived from those actual recorded aggregates.',
           '- **Engine timer caveat:** actual device Qwen output validated successfully while optional `t_p_eval_ms` and `t_eval_ms` remained zero. Wall timing and native totals are non-zero and preserved separately from these absent sub-timers.',
           '- **Metadata parser:** an early host property parser dropped final characters from getprop keys/values because CR/LF handling assumed a guaranteed LF delimiter. The manifest device map was refreshed with a delimiter-safe parser; this did not alter measured phone operation times.',
           '', '### Retained directory audit', '',
           'The following older directories are retained for audit. They do not replace the selected measurements above, and a directory without a state file is not treated as evidence of a device failure:', '',
           '| Raw directory | Recorded status / audit note |', '|---|---|']
    for folder,reason in failures:text.append('| '+folder+' | '+reason.replace('|','/')+' |')
    text+=['',
           'The L02/L10 progress file in attempt 2 contains two different PIDs but a console for only the latter; both were therefore rejected rather than cherry-picking one successful event set. Attempt 3 is the sole reported standalone lifecycle value.',
           '', '## 6. Reproducible local artifacts', '',
           '| Artifact | What it contains |', '|---|---|',
           '| `suite/raw/` | Per-attempt immutable console capture, success/failure event records, memory time series and real MOSS transcript where applicable |',
           '| `suite/status.json` | Final per-case status, raw attempt path, return codes and host durations |',
           '| `suite/manifest.json` | Device, active model hashes, input fixture hash and campaign completeness |',
           '| `suite/results/all_events.csv` | Primary requested target metric fields only; no incidental preparation rows substituted for L01 |',
           '| `suite/results/all_events_including_auxiliary.csv` | All joined device metric fields, including diagnostic pipeline and lifecycle steps, grouped by case/attempt with explicit scope |',
           '| `suite/results/memory_samples.csv` | Parsed one-second RAM time series; corrupt lines are printed rather than silently repaired |',
           '| `suite/results/bandwidth.csv` | Raw three-iteration B01/B02/B03 throughput rows |',
           '| `suite/results/summary.csv` and `summary.json` | Primary-target means/ranges, where observation count permits; auxiliary records are not mixed into target means |',
           '| `suite/results/observed-tables.md` | Human-readable table view containing raw requested event rows |',
           '| `suite/results/coverage.json` | Target presence versus missing IDs (not a substitute for case-pass semantics) |',
           '| `suite/results/per-case-provenance.json` | Binary, fixture, source and reused-transcript hashes |',
           '| `suite/results/raw-evidence-sha256.json` | SHA-256 for every file under `suite/raw/` |',
           '| `suite/results/graphs/*.png` | Generated measured scaling, memory, bandwidth and pipeline-repeatability figures |',
           '| `benchmarks/edge_performance/RUNBOOK.md` | Case map, execution rules and caveats |',
           '', 'Regenerate from repository root:', '', '```sh', 'python -I benchmarks/edge_performance/analyze_results.py', 'python -I benchmarks/edge_performance/write_report.py', '```', '',
           'Future rerun: stage the required build with `python -I benchmarks/edge_performance/stage_device.py`, then execute `python -I benchmarks/edge_performance/run_suite.py --resume`. A completed ledger safely skips old cases; choose a new suite location to collect a truly new repeat experiment instead of replacing old evidence.', '',
           '*This is the complete local device-campaign report. No GitHub push or commit was performed.*', '']
    destination=OUT/'07-device-performance-report.md'
    destination.write_text('\n'.join(text),encoding='utf-8')
    print('Validated all target IDs and wrote '+str(destination),flush=True)

if __name__=='__main__':main()
