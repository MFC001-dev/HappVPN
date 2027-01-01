#!/usr/bin/env python3
import os,json,subprocess
from pathlib import Path
root=Path(__file__).resolve().parent.parent
binary=os.environ['XRAY_BIN'];files=list((root/'verification/configs').glob('*.json'))
assert files,'Run unit tests first to export fixtures'
for p in files:
 c=json.loads(p.read_text());tun=c['inbounds'][0]['settings']
 assert all(':' not in g for g in tun['gateway'])
 assert c['dns']['queryStrategy']=='UseIPv4'
 for o in c['outbounds']:
  if o['protocol'] in ('vless','vmess','trojan','shadowsocks'):
   assert o['targetStrategy']=='ForceIPv4'
   assert o['streamSettings']['sockopt']['domainStrategy']=='ForceIPv4'
 r=subprocess.run([binary,'run','-test','-c',str(p)],capture_output=True,text=True,env={**os.environ,'XRAY_LOCATION_ASSET':str(root/'app/src/main/assets/xray')})
 if r.returncode:raise RuntimeError(p.name+'\n'+r.stdout+r.stderr)
 print('OK',p.name,flush=True)
print(f'{len(files)}/{len(files)} official Xray 26.9.30 parser + IPv4-only invariant checks passed')
