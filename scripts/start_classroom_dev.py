"""Run the USB development relay using the developer's local OAuth file."""
import json
import os
from pathlib import Path
import runpy
import sys

root = Path(__file__).resolve().parents[1]
os.chdir(root)
credentials = root / 'build' / 'google-client.json'
if not (os.environ.get('CLASSECHO_GOOGLE_CLIENT_ID') and os.environ.get('CLASSECHO_GOOGLE_CLIENT_SECRET')):
    if not credentials.is_file():
        raise SystemExit('Configure the relay OAuth environment or build/google-client.json first.')
    client = json.loads(credentials.read_text(encoding='utf-8')).get('web', {})
    if not client.get('client_id') or not client.get('client_secret'):
        raise SystemExit('The local OAuth file must contain a Web application client.')
    os.environ['CLASSECHO_GOOGLE_CLIENT_ID'] = client['client_id']
    os.environ['CLASSECHO_GOOGLE_CLIENT_SECRET'] = client['client_secret']
os.environ.setdefault('CLASSECHO_PUBLIC_URL', 'http://127.0.0.1:8766')
sys.path.insert(0, str(root / 'server'))
runpy.run_path(str(root / 'server' / 'relay.py'), run_name='__main__')
