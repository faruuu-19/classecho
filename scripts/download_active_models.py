"""Download the pinned offline models; resumable, checksum-verified ranges."""
import concurrent.futures
import hashlib
import json
import re
from pathlib import Path
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = json.loads((ROOT / 'config/active-models.json').read_text())

def download(kind):
    spec = MANIFEST[kind]
    root = ROOT / 'models'
    root.mkdir(exist_ok=True)
    out = root / spec['filename']
    def verified(path):
        if not path.exists() or path.stat().st_size != spec['bytes']:
            return False
        with path.open('rb') as f:
            return hashlib.file_digest(f, 'sha256').hexdigest() == spec['sha256']
    if verified(out):
        print('Verified', out, flush=True)
        return
    parts = root / (kind + '-parts')
    parts.mkdir(exist_ok=True)
    chunk = 8 * 1024 * 1024
    def fetch(start):
        end = min(spec['bytes'], start + chunk) - 1
        part = parts / f'{start:012d}.part'
        for attempt in range(6):
            if part.exists() and part.stat().st_size == end - start + 1:
                break
            have = part.stat().st_size if part.exists() else 0
            if have > end-start+1:
                part.unlink()
                have = 0
            offset = start + have
            tail = part.with_suffix('.tail')
            headers = part.with_suffix('.headers')
            result = subprocess.run(['curl.exe', '-L', '-f', '-sS', '--connect-timeout', '15',
                                     '--speed-limit', '1024', '--speed-time', '20', '--max-time', '120',
                                     '--max-filesize', str(end-offset+1), '-D', str(headers),
                                     '--range', f'{offset}-{end}', '-o', str(tail),
                                     spec['url'] + f'?download=true&range={offset}&fresh={time.time_ns()}'], timeout=150)
            ranges = re.findall(r'content-range:\s*bytes (\d+)-(\d+)/(\d+)',
                                headers.read_text(errors='replace').lower()) if headers.exists() else []
            if ranges and tuple(map(int,ranges[-1])) == (offset,end,spec['bytes']) and tail.exists() and tail.stat().st_size <= end-offset+1:
                with part.open('ab') as target, tail.open('rb') as source:
                    shutil.copyfileobj(source,target)
            tail.unlink(missing_ok=True)
            headers.unlink(missing_ok=True)
            if result.returncode:
                time.sleep(attempt * 0.5)
        if part.stat().st_size != end - start + 1:
            raise ValueError('Incorrect range size: ' + str(start))
        print(kind, start, "saved range", flush=True)
        return part
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        downloaded = list(pool.map(fetch, range(0, spec['bytes'], chunk)))
    temp = out.with_suffix('.partial')
    with temp.open('wb') as target:
        for part in downloaded:
            with part.open('rb') as source:
                shutil.copyfileobj(source, target, 1024 * 1024)
    if not verified(temp):
        raise ValueError('SHA-256 mismatch; no model installed')
    temp.replace(out)
    for part in downloaded:
        part.unlink()
    parts.rmdir()
    print('Verified', out, flush=True)

if __name__ == '__main__':
    for kind in sys.argv[1:] or ['asr', 'llm']:
        download(kind)
