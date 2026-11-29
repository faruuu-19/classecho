"""Run both native engines on a saved PCM clip over USB, without changing app data."""
import json
import os
import shlex
from pathlib import Path
import shutil
import subprocess
import sys
import time
import zipfile

root = Path(__file__).resolve().parents[1]
audio = Path(sys.argv[1]).resolve() if len(sys.argv)>1 else root / 'build/bilingual-benchmark/test.pcm'
if not audio.is_file() or audio.stat().st_size > 60*32000:
    raise SystemExit('Provide a mono 16-kHz signed 16-bit PCM clip under one minute')
adb = shutil.which('adb') or str(Path(os.environ.get('ANDROID_HOME', 'C:/and')) / 'platform-tools/adb.exe')
online = [line.split()[0] for line in subprocess.check_output([adb, 'devices'], text=True).splitlines()[1:] if '\tdevice' in line]
if len(online)!=1:
    raise SystemExit('Connect exactly one phone with USB debugging enabled')
work = root / 'build/active-phone-test'
work.mkdir(parents=True, exist_ok=True)
stage = '/data/local/tmp/classecho-active-test'
apk = root / 'app/build/outputs/apk/debug/app-debug.apk'
manifest = json.loads((root / 'config/active-models.json').read_text())
def run(*args):
    subprocess.run([adb, '-s', online[0], *map(str, args)], check=True)
run('shell', 'mkdir', '-p', stage)
run('push', '--sync', '-Z', apk, stage + '/app.apk')
with zipfile.ZipFile(apk) as archive:
    for member in archive.namelist():
        if member.startswith('lib/arm64-v8a/') and member.endswith('.so'):
            target = work / Path(member).name
            target.write_bytes(archive.read(member))
            run('push', '--sync', '-Z', target, stage + '/' + target.name)
for spec in manifest.values():
    run('push', '--sync', '-Z', root / 'models' / spec['filename'], stage + '/' + spec['filename'])
run('push', '--sync', '-Z', audio, stage + '/test.pcm')
tag = 'pipeline-' + str(time.time_ns())
remote_log = stage + '/' + tag + '.log'
remote_exit = stage + '/' + tag + '.exit'
arguments = ['app_process', '-Djava.library.path='+stage, '/system/bin', 'org.classecho.app.OfflineBenchmark',
             stage+'/'+manifest['asr']['filename'], stage+'/'+manifest['llm']['filename'], stage+'/test.pcm']
job = 'CLASSPATH='+stage+'/app.apk '+shlex.join(arguments)+' >'+remote_log+' 2>&1; echo $? >'+remote_exit
launch = 'nohup sh -c '+shlex.quote(job)+' </dev/null >/dev/null 2>&1 & echo $!'
pid = subprocess.check_output([adb, '-s', online[0], 'shell', launch],text=True).strip()
(work / 'job.json').write_text(json.dumps({'pid':pid,'log':remote_log,'exit':remote_exit}),encoding='utf-8')
print('Running sequential MOSS + Qwen inference. Log:', work / 'native.log', flush=True)
deadline = time.monotonic()+1800
while True:
    status = subprocess.run([adb,'-s',online[0],'shell','cat',remote_exit],capture_output=True,text=True)
    if status.returncode==0 and status.stdout.strip().isdigit():
        code = int(status.stdout.strip())
        break
    if time.monotonic()>deadline:
        raise SystemExit('Test still running or USB disconnected; job paths saved in '+str(work/'job.json'))
    time.sleep(5)
subprocess.run([adb,'-s',online[0],'pull',remote_log,str(work/'native.log')],check=True)
lines = (work / 'native.log').read_text(encoding='utf-8', errors='replace').splitlines()
rows = [line.split(' ',1)[1] for line in lines if line.startswith('CLASSECHO_OFFLINE_BENCHMARK ')]
if code or not rows:
    raise SystemExit('Native test failed; inspect ' + str(work / 'native.log'))
report = json.loads(rows[-1])
(work / 'result.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps(report, ensure_ascii=False, indent=2))
