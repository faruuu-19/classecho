"""Install the native APK and verified weights over USB, keeping existing lectures."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess

root = Path(__file__).resolve().parents[1]
manifest = json.loads((root / 'config/active-models.json').read_text())
adb = shutil.which('adb') or str(Path(os.environ.get('ANDROID_HOME', 'C:/and')) / 'platform-tools/adb.exe')
apk = root / 'app/build/outputs/apk/debug/app-debug.apk'
if not apk.is_file():
    raise SystemExit('Build the APK first')
for spec in manifest.values():
    path = root / 'models' / spec['filename']
    if not path.is_file() or path.stat().st_size != spec['bytes']:
        raise SystemExit('Download the pinned models first: ' + str(path))
    with path.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != spec['sha256']:
            raise SystemExit('Checksum mismatch: ' + str(path))
devices = subprocess.check_output([adb, 'devices'], text=True)
online = [line.split()[0] for line in devices.splitlines()[1:] if '\tdevice' in line]
if len(online) != 1:
    raise SystemExit('Connect exactly one unlocked phone and accept USB debugging')
def run(*args):
    subprocess.run([adb, '-s', online[0], *args], check=True)
run('shell', 'am', 'force-stop', 'org.classecho.app')
run('install', '-r', str(apk))
stage = '/data/local/tmp/classecho-v03'
run('shell', 'mkdir', '-p', stage)
run('shell', 'run-as', 'org.classecho.app', 'mkdir', '-p', 'files')
for spec in manifest.values():
    name = spec['filename']
    remote = stage + '/' + name
    run('push', str(root / 'models' / name), remote)
    run('shell', 'chmod', '644', remote)
    run('shell', 'run-as', 'org.classecho.app', 'cp', remote, 'files/' + name + '.partial')
    result = subprocess.check_output([adb, '-s', online[0], 'shell', 'run-as', 'org.classecho.app',
                                      'sha256sum', 'files/' + name + '.partial'], text=True)
    if result.split()[0] != spec['sha256']:
        raise SystemExit('Phone copy checksum mismatch; existing model preserved')
    run('shell', 'run-as', 'org.classecho.app', 'mv', 'files/' + name + '.partial', 'files/' + name)
    # Remove only the exact temporary file we just uploaded.
    run('shell', 'rm', remote)
run('shell', 'am', 'start', '-n', 'org.classecho.app/.MainActivity')
print('Installed APK and verified offline weights. Initial launch verifies model hashes again.')
