"""Download a pinned model from the local manifest, verifying every range and SHA."""
import concurrent.futures
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys

root=Path(__file__).resolve().parents[1]
size=sys.argv[1] if len(sys.argv)>1 else '1.5b'
entry=next(x for x in json.loads((root/'config/model-manifest.json').read_text())['notesModels'] if f'-{size}-' in x['filename'])
out=root/entry['filename']
if out.exists():
    with out.open('rb') as f:sha=hashlib.file_digest(f,'sha256').hexdigest()
    if sha==entry['sha256']:
        print('Verified existing model',out.name,flush=True);sys.exit(0)
    raise ValueError('Existing model checksum mismatch')
parts=root/'build/qwen-transcript-test'/f'{size}-download-parts'
parts.mkdir(parents=True,exist_ok=True)
chunk=16*1024*1024
def fetch(start):
    end=min(entry['bytes'],start+chunk)-1;part=parts/f'{start:012d}.part'
    if not part.exists() or part.stat().st_size!=end-start+1:
        subprocess.run(['curl.exe','--location','--silent','--show-error','--retry','2','--max-time','180',
                        '--range',f'{start}-{end}','--output',str(part),entry['url']+f'?download=true&part={start}'],check=True)
    if part.stat().st_size!=end-start+1:raise ValueError('Invalid range length')
    return part
starts=list(range(0,entry['bytes'],chunk));done=0
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
    futures={pool.submit(fetch,start):start for start in starts}
    for future in concurrent.futures.as_completed(futures):
        future.result();done+=1
        if done%8==0 or done==len(starts):print(f'Download: {done}/{len(starts)} verified parts',flush=True)
temp=out.with_suffix('.partial')
with temp.open('wb') as target:
    for start in starts:
        with (parts/f'{start:012d}.part').open('rb') as source:shutil.copyfileobj(source,target,1024*1024)
with temp.open('rb') as f:sha=hashlib.file_digest(f,'sha256').hexdigest()
if sha!=entry['sha256']:raise ValueError('Model SHA-256 mismatch')
temp.replace(out)
for start in starts:(parts/f'{start:012d}.part').unlink()
parts.rmdir()
print('Verified model:',out.name,entry['bytes'],'bytes',flush=True)
