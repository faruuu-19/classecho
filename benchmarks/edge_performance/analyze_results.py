"""Convert preserved ClassEcho device events to CSV, summaries, and charts.

Run after collecting results: python -I benchmarks/edge_performance/analyze_results.py
This script never substitutes pilot or historical numbers for missing observations.
"""
from pathlib import Path
import ast
import csv
import hashlib
import json
import statistics
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

ROOT=Path(__file__).resolve().parents[2]
BASE=ROOT/'benchmarks/edge_performance/suite'
OUT=BASE/'results'
GRAPHS=OUT/'graphs'

def parse_value(value):
    return json.loads(value) if isinstance(value,str) else value

def events(folder):
    file=folder/'progress.jsonl'
    if not file.is_file():
        # Explicit retained successful console fallback, annotated in CSV.
        lines=(folder/'console.log').read_text(encoding='utf-8',errors='replace').splitlines()
        for line in lines:
            if line.startswith('METRIC '):yield 'METRIC',json.loads(line.split(' ',1)[1])
            elif line.startswith('BANDWIDTH '):yield 'BANDWIDTH',parse_value(json.loads(line.split(' ',1)[1])['value'])
        return
    for line in file.read_text(encoding='utf-8').splitlines():
        event=json.loads(line)
        yield event['event'],parse_value(event['value'])

def runner_cases():
    module=ast.parse((ROOT/'benchmarks/edge_performance/run_suite.py').read_text())
    declaration=next(node.value for node in module.body if isinstance(node,ast.Assign)
        and any(isinstance(target,ast.Name) and target.id=='CASES' for target in node.targets))
    return ast.literal_eval(declaration)

def main():
    OUT.mkdir(exist_ok=True)
    GRAPHS.mkdir(exist_ok=True)
    cases=runner_cases()
    primary={case[0]:set(case[3]) for case in cases}
    bandwidth_case=next(case[0] for case in cases if case[1]=='bandwidth')
    primary[bandwidth_case]=set()
    status=json.loads((BASE/'status.json').read_text())
    if set(status)!=set(primary):raise SystemExit('Analysis case ledger does not match runner')
    rows=[]
    sample_rows=[]
    bandwidth=[]
    for label,state in sorted(status.items()):
        if state['status']!='passed':continue
        folder=BASE/state['raw']
        for kind,value in events(folder):
            if kind=='METRIC':
                row={'case':label,'attempt':state['attempt'],
                    'scope':'primary' if value['id'] in primary[label] else 'auxiliary',**value}
                row['source_file']=((folder/'progress.jsonl').relative_to(BASE).as_posix()
                    if (folder/'progress.jsonl').is_file()
                    else (folder/'console.log').relative_to(BASE).as_posix()+' (annotated fallback)')
                rows.append(row)
            elif kind=='BANDWIDTH':
                for result in value['results']:
                    for iteration,gigabytes in enumerate(result['gbps'],1):
                        bandwidth.append({'id':result['id'],'operation':result['operation'],
                            'iteration':iteration,'gbps':gigabytes,
                            'counted_bytes_per_iteration':result['counted_bytes_per_iteration'],
                            'case':label,'attempt':state['attempt'],'checksum':value['checksum']})
        for file in folder.glob('memory-*.jsonl'):
            for line_number,line in enumerate(file.read_text(encoding='utf-8').splitlines(),1):
                try:
                    sample_rows.append({'case':label,'attempt':state['attempt'],
                        'source_file':file.relative_to(BASE).as_posix(),'line_number':line_number,**json.loads(line)})
                except json.JSONDecodeError:
                    print(f'RETAINED CORRUPT MEMORY SAMPLE: {file.name}:{line_number}',flush=True)
    fields=sorted({key for row in rows for key in row},
        key=lambda key:({'id':0,'case':1,'stage':2,'elapsed_ms':3,'audio_seconds':4,
            'real_time_factor':5,'rss_bytes':6,'native_heap_bytes':7,'peak_rss_bytes':8}.get(key,50),key))
    def write_csv(path,items,columns):
        with path.open('w',newline='',encoding='utf-8') as f:
            writer=csv.DictWriter(f,fieldnames=columns,extrasaction='ignore')
            writer.writeheader()
            writer.writerows(items)
    # Primary targets only in all_events.csv. Auxiliary records remain in the
    # complete CSV so pipeline preparation cannot replace the L01 target.
    primary_rows=[row for row in rows if row['scope']=='primary']
    write_csv(OUT/'all_events.csv',primary_rows,fields)
    write_csv(OUT/'all_events_including_auxiliary.csv',rows,fields)
    write_csv(OUT/'memory_samples.csv',sample_rows,sorted({key for row in sample_rows for key in row}))
    write_csv(OUT/'bandwidth.csv',bandwidth,sorted({key for row in bandwidth for key in row}))
    targets=['L'+str(n).zfill(2) for n in range(1,17)]+['M'+str(n).zfill(2) for n in range(1,9)]+['B'+str(n).zfill(2) for n in range(1,4)]
    present={row['id'] for row in primary_rows}|{row['id'] for row in bandwidth}
    missing=[name for name in targets if name not in present]
    summaries=[]
    for key in sorted({row['id'] for row in rows}):
        if key not in targets:continue
        source=([row for row in primary_rows if row['id']==key]
            if key.startswith(('L','M')) else [row for row in bandwidth if row['id']==key])
        if key.startswith('B'):
            values=[float(row['gbps']) for row in source]
            summaries.append({'id':key,'observation_count':len(values),
                'mean_gbps':statistics.fmean(values),'min_gbps':min(values),'max_gbps':max(values),
                'sample_standard_deviation_gbps':statistics.stdev(values)})
            continue
        times=[float(row['elapsed_ms']) for row in source]
        rss=[int(row['rss_bytes']) for row in source]
        native=[int(row['native_heap_bytes']) for row in source]
        entry={'id':key,'observation_count':len(times),'mean_elapsed_ms':statistics.fmean(times),
            'min_elapsed_ms':min(times),'max_elapsed_ms':max(times),
            'sample_standard_deviation_ms':statistics.stdev(times) if len(times)>1 else None,
            'mean_rss_bytes':statistics.fmean(rss),'mean_native_heap_bytes':statistics.fmean(native)}
        for field in ['audio_seconds','requested_threads','segments','stage','group',
            'generation_calls','sessionCalls','sessionInputTokens','sessionOutputTokens',
            'sessionGenerationMs','sessionTotalGenerationMs']:
            if any(field in row for row in source):entry[field]=[row[field] for row in source if field in row]
        summaries.append(entry)
    provenance={str(folder.relative_to(BASE)):json.loads(file.read_text())
        for folder in (BASE/'raw').iterdir() for file in [folder/'provenance.json'] if file.is_file()}
    (OUT/'coverage.json').write_text(json.dumps({'target_count':27,
        'observed_target_count':len(targets)-len(missing),'missing_target_ids':missing,
        'all_target_ids_present':not missing,
        'note':'A presence check is not a completion flag. The runner still requires returncode 0, BENCHMARK_SUCCESS, and successful raw-file pulls. Diagnostic pipeline IDs are supplementary. L13 aliases L12 and is not additive.'},indent=2)+'\n',encoding='utf-8')
    (OUT/'per-case-provenance.json').write_text(json.dumps(provenance,indent=2)+'\n',encoding='utf-8')
    (OUT/'summary.json').write_text(json.dumps({'raw_event_count':len(rows),
        'primary_event_count':len(primary_rows),'memory_sample_count':len(sample_rows),
        'bandwidth_iteration_count':len(bandwidth),'benchmark_observations':summaries,
        'status':status},indent=2)+'\n',encoding='utf-8')
    write_csv(OUT/'summary.csv',summaries,['id','observation_count','mean_elapsed_ms',
        'min_elapsed_ms','max_elapsed_ms','sample_standard_deviation_ms','mean_rss_bytes',
        'mean_native_heap_bytes','mean_gbps','min_gbps','max_gbps','sample_standard_deviation_gbps'])
    durations=[row for row in primary_rows if row['id'] in ['L03','L04','L05','L06','L07','L09']]
    durations.sort(key=lambda row:row['audio_seconds'])
    if durations:
        fig,ax=plt.subplots(figsize=(9,5))
        x=[row['audio_seconds'] for row in durations]
        y=[row['elapsed_ms']/1000 for row in durations]
        ax.plot(x,y,color='#257de0',marker='o',markeredgecolor='#ffffff',markeredgewidth=1)
        ax.set(xlabel='Audio duration (seconds)',ylabel='MOSS wall time (seconds)',
            title='Measured MOSS Transcription Scaling',xticks=x)
        ax.set_ylim(top=max(y)*1.08)
        ax.grid(alpha=.25)
        for a,b,position in [(x[0],y[0],(0,10)),(x[-1],y[-1],(0,10))]:
            ax.annotate(f'{b:.2f}',(a,b),xytext=position,textcoords='offset points',ha='center',fontsize=9)
        fig.tight_layout()
        fig.savefig(GRAPHS/'01-moss-scaling.png',dpi=180)
        plt.close(fig)
    memory={row['id']:row for row in primary_rows if row['id'] in ['M01','M02','M03','M04','M05','M06','M07']}
    if len(memory)==7:
        fig,ax=plt.subplots(figsize=(10,5))
        stages=list(memory)
        heights=[memory[s]['rss_bytes']/(1024**3) for s in stages]
        ax.bar(stages,heights,color='#b6d5f8')
        ax.set(xlabel='Ordered lifecycle snapshot IDs (table view defines each stage)',
            ylabel='Process RSS (GiB)',title='Measured Memory Across MOSS and Qwen Lifecycles')
        ax.grid(axis='y',alpha=.25)
        ax.bar_label(ax.containers[0],fmt='%.2f',padding=3)
        ax.set_ylim(top=max(heights)*1.17)
        fig.tight_layout()
        fig.savefig(GRAPHS/'02-memory-lifecycle.png',dpi=180)
        plt.close(fig)
    if bandwidth:
        fig,ax=plt.subplots(figsize=(8,5))
        ids=['B01','B02','B03']
        values=[[row['gbps'] for row in bandwidth if row['id']==id] for id in ids]
        ax.bar(['Read','Fill','Copy'],[statistics.fmean(group) for group in values],width=.55,color='#b6d5f8')
        ax.set(xlabel='Native memory operation',ylabel='Throughput (GB/s)',
            title='Memory-bandwidth Iterations (three per operation)')
        ax.grid(axis='y',alpha=.2)
        for i,group in enumerate(values):
            ax.scatter([i-.13,i,i+.13],group,s=64,color='#257de0',edgecolor='#ffffff',linewidth=2,zorder=3)
        for i,group in enumerate(values):
            ax.annotate(f'Mean {statistics.fmean(group):.3f}',(i,statistics.fmean(group)),
                xytext=(0,-22),textcoords='offset points',ha='center',fontsize=9)
        ax.set_xlim(-.6,2.6)
        fig.tight_layout()
        fig.savefig(GRAPHS/'03-memory-bandwidth.png',dpi=180)
        plt.close(fig)
    sequential=[row for row in primary_rows if row['id']=='L16']
    if sequential:
        fig,ax=plt.subplots(figsize=(7,5))
        x=[row['repeat'] for row in sequential]
        y=[row['elapsed_ms']/1000 for row in sequential]
        ax.plot(x,y,marker='o',color='#257de0',markeredgecolor='#ffffff',markeredgewidth=1,linewidth=2,markersize=8)
        ax.set(xlabel='Consecutive pipeline run',ylabel='End-to-end wall time (seconds)',
            title='Measured Repeatability: 30-second Audio Pipelines',xticks=x)
        ax.set_ylim(min(y)-1,max(y)+1)
        ax.grid(alpha=.2)
        for a,b in zip(x,y):
            ax.annotate(f'{b:.3f}',(a,b),xytext=(0,10),textcoords='offset points',ha='center',fontsize=9)
        fig.tight_layout()
        fig.savefig(GRAPHS/'04-pipeline-repeatability.png',dpi=180)
        plt.close(fig)
    table=['# Device-observed benchmark event table','',
        'Generated from retained successful cases only. All memory values are raw bytes; decimal GB/s is distinct from binary MiB. `scope=primary` identifies one target observation; pipeline/auxiliary rows are never substituted for primary targets.','',
        '| Case | ID | Scope | Repeat | Stage | Elapsed ms | RSS bytes | Peak sampled RSS bytes | Available bytes |',
        '|---|---|---|---:|---|---:|---:|---:|---:|']
    for row in rows:
        if row['id'] in targets:
            table.append('| '+' | '.join(str(row.get(key,'')) for key in
                ['case','id','scope','repeat','stage','elapsed_ms','rss_bytes','peak_rss_bytes','available_system_ram_bytes'])+' |')
    if bandwidth:
        table+=['','## Bandwidth iterations','','| Operation | Iteration | GB/s | Counted bytes |','|---|---:|---:|---:|']
    for row in bandwidth:
        table.append('| '+row['operation']+' | '+str(row['iteration'])+' | '+str(row['gbps'])+' | '+str(row['counted_bytes_per_iteration'])+' |')
    (OUT/'observed-tables.md').write_text('\n'.join(table)+'\n',encoding='utf-8')
    digests={str(f.relative_to(BASE)):hashlib.sha256(f.read_bytes()).hexdigest()
        for f in sorted((BASE/'raw').rglob('*')) if f.is_file()}
    (OUT/'raw-evidence-sha256.json').write_text(json.dumps(digests,indent=2)+'\n',encoding='utf-8')
    print(f'CSV/PNG/JSON results saved to {OUT}\n{len(primary_rows)} primary metric rows, {len(rows)} including auxiliary, {len(sample_rows)} memory samples, {len(bandwidth)} bandwidth iterations',flush=True)

if __name__=='__main__':main()
