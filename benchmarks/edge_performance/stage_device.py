"""Stage the built benchmark without installing or replacing the phone application.

Run from repository root: python -I benchmarks/edge_performance/stage_device.py
Use a separate output directory for every measurement campaign.
"""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import zipfile

ROOT=Path(__file__).resolve().parents[2]
SERIAL=os.environ.get('CLASSECHO_SERIAL','061182512J010771')
DEVICE='/data/local/tmp/classecho-edge-performance'
APK=ROOT/'app/build/outputs/apk/debug/app-debug.apk'
MODELS=json.loads((ROOT/'config/active-models.json').read_text())

def adb(*args,check=True):
    return subprocess.run(['adb','-s',SERIAL,*map(str,args)],check=check)

def sha256(path):
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()

if not APK.is_file():raise SystemExit('Build with -PclassechoBenchmark first')
if subprocess.check_output(['adb','-s',SERIAL,'get-state'],text=True).strip()!='device':raise SystemExit('Device disconnected')
adb('shell','mkdir','-p',DEVICE,DEVICE+'/pilot',DEVICE+'/suite',DEVICE+'/diagnostics')
adb('push',ROOT/'benchmarks/edge_performance/fixtures/speech.pcm',DEVICE+'/speech.pcm')
for spec in MODELS.values():
    original='/data/local/tmp/classecho-active-test/'+spec['filename']
    checksum=subprocess.check_output(['adb','-s',SERIAL,'shell','sha256sum',original],text=True).split()[0]
    if checksum!=spec['sha256']:raise SystemExit('Staged model failed pinned checksum: '+spec['filename'])
    adb('shell','ln','-sf',original,DEVICE+'/'+spec['filename'])
adb('push',APK,DEVICE+'/benchmark.apk')
with zipfile.ZipFile(APK) as z:
    for name in ['libclassecho.so','libclassecho_llm.so']:
        adb('shell','rm','-f',DEVICE+'/'+name)
        # Columns: adb reports paths without DOS conversion when launched by the host.
        temporary=ROOT/'benchmarks/edge_performance/artifacts'/name
        temporary.parent.mkdir(exist_ok=True)
        temporary.write_bytes(z.read('lib/arm64-v8a/'+name))
        adb('push',temporary,DEVICE+'/'+name)
print(json.dumps({'serial':SERIAL,'stage':DEVICE,'apk':str(APK),'apk_sha256':sha256(APK),'models':MODELS},indent=2),flush=True)
