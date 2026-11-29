"""Run the same ClassEcho JNI engine directly on the connected Android phone."""
from pathlib import Path
import json
import subprocess
import sys

root=Path(__file__).resolve().parents[1]
work=root/'build/bilingual-benchmark'
serial=sys.argv[1]
model=sys.argv[2]
languages=sys.argv[3:] or ['auto','ur']
device='/data/local/tmp/classecho-bench'
results=[]
for language in languages:
    command=['adb','-s',serial,'shell','CLASSPATH='+device+'/app.apk','app_process',
             '-Djava.library.path='+device,'/system/bin','org.classecho.app.AsrBenchmark',device+'/'+model,device+'/test.pcm',language]
    log=work/f'phone-{model}-{language}.log'
    print('Starting phone benchmark:',model,language,flush=True)
    with log.open('wb') as out:
        result=subprocess.run(command,stdout=out,stderr=subprocess.STDOUT,timeout=600)
    text=log.read_text(encoding='utf-8',errors='replace')
    lines=[line for line in text.splitlines() if line.startswith('CLASSECHO_BENCHMARK ')]
    if result.returncode or not lines:
        print(text[-5000:],flush=True);raise RuntimeError('Phone benchmark failed; see '+str(log))
    row=json.loads(lines[-1].split(' ',1)[1]);results.append(row)
    print(json.dumps(row,ensure_ascii=False),flush=True)
    (work/f'phone-{model}.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
