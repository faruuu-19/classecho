"""Copy one saved ClassEcho test clip via USB; never uploads audio."""
import json
import pathlib
import sqlite3
import subprocess
import sys
import wave

serial=sys.argv[1] if len(sys.argv)>1 else '061182512J010771'
root=pathlib.Path(__file__).resolve().parents[1]/'build/bilingual-benchmark'
root.mkdir(exist_ok=True,parents=True)
def read(path):
    return subprocess.run(['adb','-s',serial,'exec-out','run-as','org.classecho.app','cat',path],capture_output=True,check=True).stdout
(root/'phone.db').write_bytes(read('databases/classecho.db'))
db=sqlite3.connect(root/'phone.db');db.row_factory=sqlite3.Row
assert db.execute('pragma quick_check').fetchone()[0]=='ok'
lecture=db.execute('select * from lecture order by id limit 1').fetchone()
parts=db.execute('select * from part where lecture=? order by base_ms,id',(lecture['id'],)).fetchall()
raw=b''.join(read(p['path']) for p in parts)
(root/'test.pcm').write_bytes(raw)
with wave.open(str(root/'test.wav'),'wb') as out:
    out.setnchannels(1);out.setsampwidth(2);out.setframerate(16000);out.writeframes(raw)
text='\n'.join(x[0] for x in db.execute('select text from segment where lecture=? order by start_ms,id',(lecture['id'],)))
(root/'tiny-original.txt').write_text(text,encoding='utf-8')
print(json.dumps({'lecture':lecture['id'],'audio_seconds':len(raw)/32000,'transcript_saved':True}),flush=True)
