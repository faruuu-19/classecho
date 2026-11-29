"""Restore the development relay's USB route after a phone reconnects."""
from pathlib import Path
import subprocess
import time

adb = Path('C:/and/platform-tools/adb.exe')
port = 'tcp:8766'

def run(*args):
    return subprocess.run([str(adb), *args], capture_output=True, text=True,
                          timeout=10, creationflags=subprocess.CREATE_NO_WINDOW)

while True:
    try:
        devices = run('devices')
        for line in devices.stdout.splitlines()[1:]:
            fields = line.split()
            if len(fields) < 2 or fields[1] != 'device':
                continue
            serial = fields[0]
            routes = run('-s', serial, 'reverse', '--list')
            if routes.returncode == 0 and not any(
                    row.split()[-2:] == [port, port]
                    for row in routes.stdout.splitlines()):
                run('-s', serial, 'reverse', port, port)
    except (OSError, subprocess.TimeoutExpired):
        pass
    time.sleep(5)
