"""Sequential local CPU benchmarks on the same saved clip; no audio uploads."""
import json
import os
import pathlib
import subprocess
import sys
import time

root=pathlib.Path(__file__).resolve().parents[1]
work=root/'build/bilingual-benchmark'
cli=work/'whisper-tools/Release/whisper-cli.exe'
models={'tiny':root/'app/src/main/assets/models/ggml-tiny.bin',
        'stock-base':work/'ggml-base.bin',
        'stock-small':work/'ggml-small.bin',
        'bilingual-f16':work/'ggml-small-ur-en-f16.bin',
        'bilingual-q5':work/'ggml-small-ur-en-q5_0.bin'}
selected=sys.argv[1:] or list(models)
results=[]
for name in selected:
    for language in os.environ.get('CLASSECHO_BENCH_LANGUAGES','auto,ur').split(','):
        no_timestamps=os.environ.get('CLASSECHO_BENCH_NOTIMESTAMPS')=='1'
        suffix='-nt' if no_timestamps else ''
        output=work/f'{name}-{language}{suffix}'
        command=[str(cli),'-m',str(models[name]),'-f',str(work/'test.wav'),'-l',language,
                 '-t','4','-bs','1','-bo','5','-mc','0','-ng','-oj','-otxt','-of',str(output)]
        if no_timestamps:command.append('-nt')
        print('Starting',name,language,flush=True)
        began=time.perf_counter()
        with output.with_suffix('.stdout.log').open('wb') as out,output.with_suffix('.stderr.log').open('wb') as err:
            subprocess.run(command,stdout=out,stderr=err,check=True)
        elapsed=time.perf_counter()-began
        text=output.with_suffix('.txt').read_text(encoding='utf-8').strip()
        detail=json.loads(output.with_suffix('.json').read_text(encoding='utf-8'))
        row={'model':name,'requested_language':language,'no_timestamps':no_timestamps,'wall_seconds_including_load':round(elapsed,2),'text':text,'runtime':'Windows CPU whisper.cpp v1.8.2','threads':4,'audio_seconds':28.26,'result_language':detail.get('result',{}).get('language')}
        results.append(row)
        (work/f'benchmark-{name}{suffix}.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        print(json.dumps(row,ensure_ascii=False),flush=True)
