"""Stage a native benchmark in /data/local/tmp, without modifying app data."""
from pathlib import Path
import subprocess
import sys
import zipfile

root=Path(__file__).resolve().parents[1]
serial=sys.argv[1] if len(sys.argv)>1 else '061182512J010771'
work=root/'build/bilingual-benchmark'
apk=root/'app/build/outputs/apk/debug/app-debug.apk'
native=work/'libclassecho.so'
with zipfile.ZipFile(apk) as archive:
    native.write_bytes(archive.read('lib/arm64-v8a/libclassecho.so'))
def adb(*args):subprocess.run(['adb','-s',serial,*map(str,args)],check=True)
adb('shell','mkdir','-p','/data/local/tmp/classecho-bench')
for source,name in [(apk,'app.apk'),(native,'libclassecho.so'),(work/'test.pcm','test.pcm'),(root/'app/src/main/assets/models/ggml-tiny.bin','tiny.bin')]:
    adb('push',source,'/data/local/tmp/classecho-bench/'+name)
print('Native phone benchmark staged; saved lectures unchanged',flush=True)
