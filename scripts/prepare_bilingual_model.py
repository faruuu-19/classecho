"""Download the pinned bilingual checkpoint and the upstream tokenizer assets."""
import os
os.environ['HF_HUB_DISABLE_XET'] = '1'
from pathlib import Path
from huggingface_hub import snapshot_download

root = Path(__file__).resolve().parents[1]
destination = root / 'build' / 'bilingual-benchmark' / 'hf-model'
snapshot_download('ubaidngt/whisper-small-ur-en',
                  revision='40f79e1e68ba9bdff442c23ddcc8ea1ec64fde0b',
                  allow_patterns=['*.json', 'README.md'],
                  local_dir=destination)
snapshot_download('openai/whisper-small',
                  allow_patterns=['vocab.json', 'added_tokens.json', 'merges.txt',
                                  'tokenizer.json', 'tokenizer_config.json', 'special_tokens_map.json'],
                  local_dir=destination)
print('Bilingual checkpoint and tokenizer ready:', destination, flush=True)
