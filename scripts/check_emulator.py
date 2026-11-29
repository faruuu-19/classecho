"""Bounded diagnostics for the development emulator only."""
import subprocess

for args in (
    ['shell', 'pidof', 'org.classecho.app'],
    ['shell', 'dumpsys', 'activity', 'instrumentation'],
    ['exec-out', 'run-as', 'org.classecho.app', 'ls', '-l', 'files/qwen.gguf'],
    ['logcat', '-d', '-t', '40', '-s', 'AndroidRuntime', 'TestRunner'],
):
    try:
        result = subprocess.run(['adb', '-s', 'emulator-5554', *args], capture_output=True,
                                text=True, timeout=12, encoding='utf-8', errors='replace')
        print(' '.join(args), result.stdout[:10000], result.stderr[:1000], flush=True)
    except subprocess.TimeoutExpired:
        print('Timed out:', ' '.join(args), flush=True)
