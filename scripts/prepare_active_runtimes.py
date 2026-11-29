"""Fetch exact runtime revisions and apply the small ClassEcho MOSS patch."""
import json
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
manifest = json.loads((root / 'config/active-models.json').read_text())

def run(*args):
    subprocess.run(args, cwd=root, check=True)

for kind, folder, url in [
    ('asr', 'moss-transcribe.cpp', 'https://github.com/localai-org/moss-transcribe.cpp'),
    ('llm', 'llama-current', 'https://github.com/ggml-org/llama.cpp'),
]:
    path = root / 'third_party' / folder
    commit = manifest[kind]['runtime_commit']
    if not path.exists():
        run('git', 'clone', '--no-checkout', '--filter=blob:none', url, str(path))
        run('git', '-C', str(path), 'checkout', commit)
    head = subprocess.check_output(['git', '-C', str(path), 'rev-parse', 'HEAD'], text=True).strip()
    if head != commit:
        raise RuntimeError(f'{folder} is at {head}; expected {commit}. Preserve local changes before switching.')
    if kind == 'asr':
        run('git', '-C', str(path), 'submodule', 'update', '--init', '--recursive')
        patch = str(root / 'config/moss-classecho.patch')
        already = subprocess.run(['git', '-C', str(path), 'apply', '--reverse', '--check', patch], capture_output=True)
        if already.returncode:
            run('git', '-C', str(path), 'apply', '--check', patch)
            run('git', '-C', str(path), 'apply', patch)
    print('Prepared', folder, commit)
