"""Foreground, resumable ClassEcho device benchmark suite.

Run from repository root:
    python -I benchmarks/edge_performance/run_suite.py [--resume] [--case LABEL]
All timings are measured on-device inside a synchronous app_process invocation.
No approval or host scheduling interval is included. Never installs the app,
accesses its database, downloads data, or uses a background device command.
"""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess
import time

os.environ.setdefault('MSYS_NO_PATHCONV','1')
os.environ.setdefault('MSYS2_ARG_CONV_EXCL','*')
ROOT=Path(__file__).resolve().parents[2]
SERIAL=os.environ.get('CLASSECHO_SERIAL','061182512J010771')
DEVICE='/data/local/tmp/classecho-edge-performance'
APK=ROOT/'app/build/outputs/apk/debug/app-debug.apk'
# label, Java group, optional duration/thread args, expected IDs, timeout seconds
CASES=[
    ('L01-prepare','prepare',[],['L01'],120),
    ('L02-L10-moss-lifecycle','moss-lifecycle',[],['L02','L10'],300),
    ('L03-moss-05','durations',[5],['L03'],900),
    ('L04-moss-10','durations',[10],['L04'],900),
    ('L05-moss-20','durations',[20],['L05'],1200),
    ('L06-moss-25','durations',[25],['L06'],1200),
    ('L07-moss-30','durations',[30],['L07'],1500),
    ('L08-moss-30-threads-2','durations',[30,2],['L08'],1800),
    ('L09-moss-15','durations',[15],['L09'],1200),
    ('L11-L15-qwen','qwen',[],['L11','L12','L13','L14','L15'],1800),
    ('L16-M08-sequential','sequential',[],['L16','M08'],5400),
    ('M01-M07-inference','memory',[],['M01','M02','M03','M04','M05','M06','M07'],1500),
    ('B01-B03-bandwidth','bandwidth',[],['B01','B02','B03'],120),
]

def adb(*args,timeout=120,check=True):
    return subprocess.run(['adb','-s',SERIAL,*map(str,args)],text=True,capture_output=True,timeout=timeout,check=check)

def props():
    text=adb('shell','getprop').stdout
    result={}
    for line in text.splitlines():
        if not line.startswith('[') or ']: [' not in line or not line.endswith(']'):continue
        key,value=line[1:-1].split(']: [',1)
        result[key]=value
    return result

def digest(path):
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--resume',action='store_true')
    parser.add_argument('--case')
    args=parser.parse_args()
    output=ROOT/'benchmarks/edge_performance/suite'
    raw=output/'raw';raw.mkdir(parents=True,exist_ok=True)
    selected=[item for item in CASES if args.case in [None,item[0]]]
    if not selected:raise SystemExit('Unknown case: '+str(args.case))
    if adb('get-state').stdout.strip()!='device':raise SystemExit('Phone disconnected')
    manifest=output/'manifest.json'
    if not manifest.exists():
        manifest.write_text(json.dumps({'schema':'classecho-edge-performance/v1','status':'running','serial':SERIAL,'device':props(),'apk_sha256':digest(APK),'fixture_sha256':digest(ROOT/'benchmarks/edge_performance/fixtures/speech.pcm'),'models':json.loads((ROOT/'config/active-models.json').read_text()),'human_command_approvals_during_device_execution':False,'L13':'Shared with L12; never additive','B01_B03':'Three native repetitions; copy counts read + write'},indent=2)+'\n',encoding='utf-8')
    statusfile=output/'status.json'
    statuses=json.loads(statusfile.read_text()) if args.resume and statusfile.exists() else {}
    for label,group,tail,expected,timeout in selected:
        if statuses.get(label,{}).get('status')=='passed':print('SKIP '+label,flush=True);continue
        attempt=max(statuses.get(label,{}).get('attempt',0),max([0]+[int(path.name.rsplit('attempt',1)[1]) for path in raw.glob(label+'-attempt*')]))+1
        dest=raw/(label+'-attempt'+str(attempt));dest.mkdir(parents=True,exist_ok=False)
        remote=DEVICE+'/runs/'+label+'-attempt'+str(attempt)
        print('\nSTART '+label+' UTC '+time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime()),flush=True)
        adb('shell','mkdir','-p',remote)
        # Reuse the unpolluted L07 transcript in the dedicated Qwen/memory cases.
        # This is a prerequisite inference, not part of either case's Qwen or
        # memory timing; the source transcript is retained with its original case.
        if group in ['qwen','memory']:
            root_run=statuses.get('L07-moss-30',{})
            if root_run.get('status')!='passed':raise RuntimeError('L07 must pass before '+label)
            transcript=raw/root_run['raw'].split('/')[-1]/'moss-30.json'
            if not transcript.is_file():raise RuntimeError('L07 transcript is missing')
            (dest/transcript.name).write_bytes(transcript.read_bytes())
            adb('push',transcript,remote+'/moss-30.json')
        provenance={'apk_sha256':digest(APK),'fixture_sha256':digest(ROOT/'benchmarks/edge_performance/fixtures/speech.pcm'),'performance_sources':{}}
        for file in [ROOT/'app/src/debug/java/org/classecho/app/EdgePerformance.java',ROOT/'llm/src/main/cpp/bridge.cpp',ROOT/'app/src/main/cpp/bridge.cpp',ROOT/'app/src/debug/cpp/bandwidth_benchmark.cpp']:
            provenance['performance_sources'][str(file.relative_to(ROOT)).replace('\\','/')]=digest(file)
        if group in ['qwen','memory']:
            provenance['moss_transcript_reused']={'case':'L07-moss-30','attempt':root_run['attempt'],'sha256':digest(transcript)}
        (dest/'provenance.json').write_text(json.dumps(provenance,indent=2)+'\n',encoding='utf-8')
        command=['CLASSPATH='+DEVICE+'/benchmark.apk','CLASSECHO_OUTPUT='+remote,'app_process','-Djava.library.path='+DEVICE,'/system/bin','org.classecho.app.EdgePerformance',group,str(attempt),DEVICE+'/speech.pcm',*map(str,tail)]
        start=time.time()
        try:
            process=subprocess.run(['adb','-s',SERIAL,'shell',*command],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout)
            code=process.returncode;data=process.stdout;reason=''
        except subprocess.TimeoutExpired as error:
            code=124;data=error.stdout or b'';reason='Case exceeded assigned timeout'
        (dest/'console.log').write_bytes(data)
        text=data.decode('utf-8',errors='replace')
        pull_result=adb('pull',remote+'/progress.jsonl',str(dest/'progress.jsonl'),timeout=180,check=False)
        listing=adb('shell','ls',remote,check=False).stdout.splitlines()
        for name in listing:
            if name.startswith('memory-') or name=='moss-30.json':
                pulled=adb('pull',remote+'/'+name,str(dest/name),timeout=180,check=False)
                if pulled.returncode:print('PULL WARNING '+name,flush=True)
        readme=dest/'LOCAL_STATUS.json'
        progress=dest/'progress.jsonl'
        events=[json.loads(line) for line in progress.read_text(encoding='utf-8').splitlines()] if progress.exists() else []
        metrics=[json.loads(event['value']) if isinstance(event['value'],str) else event['value'] for event in events if event.get('event')=='METRIC']
        present={entry['id'] for entry in metrics}
        bandwidth=[json.loads(event['value']) if isinstance(event['value'],str) else event['value'] for event in events if event.get('event')=='BANDWIDTH']
        if bandwidth:present.update(item['id'] for item in bandwidth[0]['results'])
        missing=[name for name in expected if name not in present]
        passed=code==0 and any(event.get('event')=='BENCHMARK_SUCCESS' for event in events) and not missing and pull_result.returncode==0
        statuses[label]={'status':'passed' if passed else 'failed','attempt':attempt,'host_seconds':time.time()-start,'device_returncode':code,'missing_ids':missing,'reason':reason,'raw':str(dest.relative_to(output)).replace('\\','/')}
        readme.write_text(json.dumps({'case':label,'status':statuses[label],'console_log_preserved':True,'progress_pull_returncode':pull_result.returncode},indent=2)+'\n',encoding='utf-8')
        statusfile.write_text(json.dumps(statuses,indent=2)+'\n',encoding='utf-8')
        print(('PASS ' if passed else 'FAIL ')+label+' rc='+str(code),flush=True)
        for line in text.splitlines():
            if line.startswith(('METRIC ','BANDWIDTH ','BENCHMARK_FAILURE')):print(line,flush=True)
    complete=all(statuses.get(item[0],{}).get('status')=='passed' for item in selected)
    info=json.loads(manifest.read_text());info['status']='complete' if all(statuses.get(item[0],{}).get('status')=='passed' for item in CASES) else 'incomplete'
    # Old props() removed the last character of every key and value. Refresh the
    # whole metadata map; actual measurements were unaffected by this host bug.
    if 'legacy_device_property_parser_clipped_last_characters' not in info:
        info['device']=props()
        info['legacy_device_property_parser_clipped_last_characters']=True
        info['device_refreshed_utc']=time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime())
    manifest.write_text(json.dumps(info,indent=2)+'\n',encoding='utf-8')
    print('DONE '+json.dumps({key:value['status'] for key,value in statuses.items()},sort_keys=True),flush=True)
    if not complete:raise SystemExit(2)

if __name__=='__main__':main()
