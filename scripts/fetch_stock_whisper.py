"""Verified range downloads for stock ggml Whisper files, with bounded requests."""
import concurrent.futures
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys

name=sys.argv[1]
profiles={'base':(147951465,'60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe'),
          'small':(487601967,'1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b')}
size,sha=profiles[name]
root=Path(__file__).resolve().parents[1]/'build/bilingual-benchmark'
out=root/f'ggml-{name}.bin'; parts=root/f'{name}-download-parts';parts.mkdir(exist_ok=True)
if out.exists():
    with out.open('rb') as f:cached=hashlib.file_digest(f,'sha256').hexdigest()
    if cached==sha:
        print('Verified existing stock Whisper',name,flush=True)
        if not any(parts.iterdir()):parts.rmdir()
        sys.exit(0)
url=f'https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-{name}.bin?download=true'
chunk=8*1024*1024
def fetch(start):
    end=min(size,start+chunk)-1;path=parts/f'{start:012d}.part'
    if not path.exists() or path.stat().st_size!=end-start+1:
        subprocess.run(['curl.exe','--location','--silent','--show-error','--retry','2','--max-time','90',
                        '--range',f'{start}-{end}','--output',str(path),url],check=True)
    if path.stat().st_size!=end-start+1:raise ValueError('Server returned an incorrect range length')
    return path
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
    downloaded=list(pool.map(fetch,range(0,size,chunk)))
temporary=out.with_suffix('.partial')
with temporary.open('wb') as target:
    for path in downloaded:
        with path.open('rb') as source:shutil.copyfileobj(source,target,1024*1024)
with temporary.open('rb') as f:actual=hashlib.file_digest(f,'sha256').hexdigest()
if actual!=sha:raise ValueError('Model checksum mismatch')
temporary.replace(out)
for path in downloaded:path.unlink()
parts.rmdir()
print('Verified stock Whisper',name,size,'bytes',flush=True)
