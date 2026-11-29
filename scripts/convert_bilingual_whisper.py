"""Convert the pinned SafeTensors checkpoint using whisper.cpp's HF tensor mapping.

The bundled multilingual tiny model supplies the identical 80-bin mel filters.
No checkpoint code or pickle is executed. Output is unquantized ggml f16.
"""
import ast
import hashlib
import json
import struct
from pathlib import Path
import numpy as np
from safetensors import safe_open

root=Path(__file__).resolve().parents[1]
work=root/'build/bilingual-benchmark'
source=work/'hf-model'
weights=source/'model.safetensors'
expected='636ec046fedc0eb53ddb001ed815f2b8b41779e8ed75660273c4217c41c93ffa'
with weights.open('rb') as f:
    actual=hashlib.file_digest(f,'sha256').hexdigest()
if actual!=expected:
    raise ValueError('The pinned checkpoint checksum does not match')
config=json.loads((source/'config.json').read_text())
upstream=ast.parse((root/'third_party/whisper.cpp/models/convert-h5-to-ggml.py').read_text(encoding='utf-8'))
mapping=next(ast.literal_eval(n.value) for n in upstream.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='conv_map' for t in n.targets))

def byte_decoder():
    # Match OpenAI's bytes_to_unicode mapping exactly, including omitted byte values.
    base=list(range(33,127))+list(range(161,173))+list(range(174,256))
    pairs={b:b for b in base}; extra=0
    for b in range(256):
        if b not in pairs: pairs[b]=256+extra; extra+=1
    return {chr(v):k for k,v in pairs.items()}

output=work/'ggml-small-ur-en-f16.bin'
temporary=output.with_suffix('.partial')
with temporary.open('wb') as out:
    header=[0x67676d6c,config['vocab_size'],config['max_source_positions'],config['d_model'],config['encoder_attention_heads'],config['encoder_layers'],config['max_target_positions'],config['d_model'],config['decoder_attention_heads'],config['decoder_layers'],config['num_mel_bins'],1]
    out.write(struct.pack('<12i',*header))
    with (root/'app/src/main/assets/models/ggml-tiny.bin').open('rb') as tiny:
        tiny.seek(48); dims=tiny.read(8); rows,cols=struct.unpack('<2i',dims)
        assert rows==config['num_mel_bins']==80 and cols==201
        filters=tiny.read(rows*cols*4); assert len(filters)==rows*cols*4
        out.write(dims);out.write(filters)
    vocab=json.loads((source/'vocab.json').read_text(encoding='utf-8')); decoder=byte_decoder()
    out.write(struct.pack('<i',len(vocab)))
    for token,_ in sorted(vocab.items(),key=lambda item:item[1]):
        raw=bytes(decoder[c] for c in token);out.write(struct.pack('<i',len(raw)));out.write(raw)
    count=0
    with safe_open(weights,framework='numpy') as checkpoint:
        keys=set(checkpoint.keys())
        assert 'model.decoder.embed_tokens.weight' in keys
        for original in sorted(keys):
            if original=='proj_out.weight':continue
            pieces=original.split('.')[1:]
            if pieces[1]=='layers':
                pieces[1]='blocks'; middle='.'.join(pieces[3:-1])
                converted=('attn.key' if pieces[0]=='encoder' else 'cross_attn.key') if middle=='encoder_attn.k_proj' else mapping[middle]
                name='.'.join(pieces[:3]+[converted]+pieces[-1:])
            else:
                name='.'.join(pieces);name=mapping.get(name,name)
            data=checkpoint.get_tensor(original).squeeze()
            if name in ('encoder.conv1.bias','encoder.conv2.bias'):data=data.reshape(-1,1)
            f32=data.ndim<2 or name in ('encoder.conv1.bias','encoder.conv2.bias','encoder.positional_embedding','decoder.positional_embedding')
            data=data.astype('<f4' if f32 else '<f2')
            raw=name.encode();out.write(struct.pack('<3i',data.ndim,len(raw),0 if f32 else 1))
            out.write(struct.pack('<'+'i'*data.ndim,*reversed(data.shape)));out.write(raw);data.tofile(out);count+=1
temporary.replace(output)
with output.open('rb') as f: sha=hashlib.file_digest(f,'sha256').hexdigest()
manifest={'repo':'ubaidngt/whisper-small-ur-en','revision':'40f79e1e68ba9bdff442c23ddcc8ea1ec64fde0b','source_sha256':expected,'file':output.name,'bytes':output.stat().st_size,'sha256':sha,'tensors':count,'license':'Apache-2.0'}
(work/'converted-model.json').write_text(json.dumps(manifest,indent=2)+'\n')
print(json.dumps(manifest),flush=True)
