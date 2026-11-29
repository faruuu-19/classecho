"""Run host-side regression suites and save machine-readable evidence.

Usage: python scripts/run_host_tests.py
Android instrumentation and native model inference are separate device checks.
"""
import datetime
import json
from pathlib import Path
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'build' / 'host-tests'


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    classes = OUT / 'classes'
    classes.mkdir(exist_ok=True)
    source = ROOT / 'app/src/main/java/org/classecho/app'
    names = ['DateRules', 'DateMentions', 'Extraction', 'CalendarExport',
             'AudioWindows', 'ModelFiles']
    commands = [
        ('sqlite', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tests', '-v']),
        ('java_compile', ['javac', '-encoding', 'UTF-8', '-d', str(classes)] +
         [str(source / (name + '.java')) for name in names] +
         [str(ROOT / 'tests' / (name + '.java')) for name in ['LogicTest', 'ModelFilesTest', 'BoundaryTest']]),
        ('logic', ['java', '-cp', str(classes), 'org.classecho.app.LogicTest']),
        ('model_integrity', ['java', '-cp', str(classes), 'org.classecho.app.ModelFilesTest']),
        ('boundaries', ['java', '-cp', str(classes), 'org.classecho.app.BoundaryTest']),
    ]
    results = []
    compiled = False
    for name, command in commands:
        if name in ('logic', 'model_integrity', 'boundaries') and not compiled:
            results.append(dict(suite=name, status='blocked', reason='Java compilation failed'))
            continue
        start = time.monotonic()
        try:
            command[0] = shutil.which(command[0]) or command[0]
            process = subprocess.run(command, cwd=ROOT, capture_output=True,
                                     text=True, encoding='utf-8', errors='replace', timeout=180)
            output = process.stdout + process.stderr
            status = 'passed' if process.returncode == 0 else 'failed'
            result = dict(suite=name, status=status, exit_code=process.returncode)
        except (OSError, subprocess.TimeoutExpired) as error:
            output = str(error)
            result = dict(suite=name, status='blocked', reason=output)
        (OUT / (name + '.log')).write_text(output, encoding='utf-8')
        result['seconds'] = round(time.monotonic() - start, 3)
        results.append(result)
        if name == 'java_compile':
            compiled = result['status'] == 'passed'
        print(name + ': ' + result['status'], flush=True)
    report = dict(timestamp_utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
                  results=results,
                  scope='Host regression only; does not establish Android, native AI, accuracy, performance, or beta acceptance.')
    (OUT / 'results.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    return 0 if all(row['status'] == 'passed' for row in results) else 1


if __name__ == '__main__':
    sys.exit(main())
