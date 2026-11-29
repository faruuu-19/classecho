"""A focused follow-up after the full-transcript 0.5B test repeated itself."""
from pathlib import Path
import json
import subprocess
import sys
import time

root=Path(__file__).resolve().parents[1]
base_work=root/'build/qwen-transcript-test'
size=sys.argv[1] if len(sys.argv)>1 else '0.5b'
if size not in ('0.5b','1.5b'):raise ValueError('Choose 0.5b or 1.5b')
work=base_work if size=='0.5b' else base_work/size
work.mkdir(parents=True,exist_ok=True)
last=(root/'build/bilingual-benchmark/stock-base-auto.txt').read_text(encoding='utf-8').strip().splitlines()[-1].strip()
prompt='<|im_start|>system\nTranslate noisy Roman Urdu into English. If a word is unclear, say so. Do not add facts.\n<|im_end|>\n<|im_start|>user\nWhat does this mean?\n'+last+'\n<|im_end|>\n<|im_start|>assistant\n'
source=work/'focused-prompt.txt';source.write_text(prompt,encoding='utf-8')
command=[str(base_work/'runner/llama-cli.exe'),'-m',str(root/f'qwen2.5-{size}-instruct-q4_k_m.gguf'),'-f',str(source),
         '-n','180','-c','2048','-t','4','-tb','4','-b','256','-ub','128','-ngl','0','--temp','0','--seed','0',
         '--repeat-penalty','1.1','--no-display-prompt','--no-warmup','--simple-io','-no-cnv']
began=time.perf_counter()
with (work/'focused-output.txt').open('wb') as out,(work/'focused-stderr.log').open('wb') as err:
    result=subprocess.run(command,stdin=subprocess.DEVNULL,stdout=out,stderr=err,timeout=120)
output=(work/'focused-output.txt').read_text(encoding='utf-8',errors='replace').strip()
row={'model':f'Qwen2.5-{size}-Instruct Q4_K_M','input':last,'repeat_penalty':1.1,'max_tokens':180,'wall_seconds':round(time.perf_counter()-began,2),'exit_code':result.returncode,'output':output}
(work/'focused-result.json').write_text(json.dumps(row,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print(json.dumps(row,ensure_ascii=False),flush=True)
