#!/usr/bin/env python3
"""Linux Xray 26.9.30 local smoke using Android-generated configurations.
Android TUN/UID are not exercised. SOCKS inlet and local SOCKS upstream replace
TUN and VLESS, preserving generated ForceIPv4 and DNS/IPv6-guard policies.
"""
import json, os, socket, socketserver, struct, subprocess, tempfile, threading, time
from pathlib import Path
ROOT=Path(__file__).resolve().parent.parent
BIN=os.environ['XRAY_BIN']
proxy_http=0
proxy_origin_types=[]
origin_port=0

def readn(s,n):
 b=b''
 while len(b)<n:
  a=s.recv(n-len(b))
  if not a: raise EOFError()
  b+=a
 return b

def freeport():
 with socket.socket() as s:s.bind(('127.0.0.1',0));return s.getsockname()[1]

class Server(socketserver.ThreadingTCPServer):
 allow_reuse_address=True
 daemon_threads=True
class Origin(socketserver.BaseRequestHandler):
 def handle(self):
  try:
   self.request.settimeout(3);self.request.recv(16384)
   self.request.sendall(b'HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok')
  except (OSError,EOFError):pass
class DNS(socketserver.BaseRequestHandler):
 def handle(self):
  try:
   self.request.settimeout(4)
   while True:
    q=readn(self.request,struct.unpack('!H',readn(self.request,2))[0]);end=12
    while q[end]:end+=1+q[end]
    end+=5;typ=struct.unpack('!H',q[end-4:end-2])[0]
    answer=b'\xc0\x0c\x00\x01\x00\x01\x00\x00\x00\x3c\x00\x04\x7f\x00\x00\x01' if typ==1 and b'v6only' not in q else b''
    msg=q[:2]+b'\x81\x80\x00\x01'+struct.pack('!H',bool(answer))+b'\0\0\0\0'+q[12:end]+answer
    self.request.sendall(struct.pack('!H',len(msg))+msg)
  except (OSError,EOFError,IndexError):pass
class Proxy(socketserver.BaseRequestHandler):
 def handle(self):
  global proxy_http
  try:
   s=self.request;s.settimeout(4);v,n=readn(s,2);readn(s,n);s.sendall(b'\x05\x00')
   v,cmd,rsv,typ=readn(s,4)
   if typ==1:host=socket.inet_ntoa(readn(s,4))
   elif typ==3:host=readn(s,readn(s,1)[0]).decode()
   elif typ==4:host=socket.inet_ntop(socket.AF_INET6,readn(s,16))
   else:return
   port=struct.unpack('!H',readn(s,2))[0]
   # Fixture DNS names resolve only to the loopback fixture.
   if host.endswith('.test'):host='127.0.0.1'
   if host not in ('127.0.0.1','::1'):raise RuntimeError('fixture attempted external access: '+host)
   upstream=socket.create_connection((host,port),timeout=4)
   if port==origin_port:
    proxy_http+=1;proxy_origin_types.append(typ)
   s.sendall(b'\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x00')
   def pump(a,b):
    try:
     while True:
      data=a.recv(16384)
      if not data:break
      b.sendall(data)
    except OSError:pass
    try:b.shutdown(socket.SHUT_WR)
    except OSError:pass
   t=threading.Thread(target=pump,args=(s,upstream),daemon=True);t.start();pump(upstream,s);upstream.close()
  except (OSError,EOFError):pass

def start(kind):
 server=Server(('127.0.0.1',0),kind);threading.Thread(target=server.serve_forever,daemon=True).start();return server

def dnsquery(port,qtype=1):
 name=b''.join(bytes([len(x)])+x for x in b'example.test'.split(b'.'))+b'\0'
 q=b'\x12\x34\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00'+name+struct.pack('!HH',qtype,1)
 with socket.create_connection(('127.0.0.1',port),timeout=4) as s:
  s.sendall(struct.pack('!H',len(q))+q);r=readn(s,struct.unpack('!H',readn(s,2))[0])
  if qtype==28:
   assert r[3]&15==0 and struct.unpack('!H',r[6:8])[0]==0, r.hex()
   return None
  return socket.inet_ntoa(r[-4:])
def request(port,ip,send_host=True):
 try:
  with socket.create_connection(('127.0.0.1',port),timeout=4) as s:
   s.settimeout(4);s.sendall(b'\x05\x01\x00');assert readn(s,2)==b'\x05\x00'
   try: address=b'\x01'+socket.inet_pton(socket.AF_INET,ip)
   except OSError:
    try: address=b'\x04'+socket.inet_pton(socket.AF_INET6,ip)
    except OSError: address=b'\x03'+bytes([len(ip)])+ip.encode()
   s.sendall(b'\x05\x01\x00'+address+struct.pack('!H',origin_port));head=readn(s,4)
   if head[1]!=0:return False
   if head[3]==1:readn(s,6)
   elif head[3]==4:readn(s,18)
   elif head[3]==3:readn(s,readn(s,1)[0]+2)
   host=ip if ip.endswith('.test') else 'example.test'
   s.sendall(f'GET / HTTP/1.1\r\nHost: {host}:{origin_port}\r\nConnection: close\r\n\r\n'.encode() if send_host else b'GET / HTTP/1.0\r\n\r\n')
   return b'200 OK' in s.recv(16384)
 except (OSError,EOFError):return False

servers=[start(Origin),start(DNS),start(Proxy)];origin_port=servers[0].server_address[1]
try:
 fixtures=[]
 for name,fake,target,destination in [
  ('real-proxy',False,'proxy',None),('fake-proxy',True,'proxy',None),
  ('real-direct',False,'direct',None),('fake-direct',True,'direct',None),
  ('no-A-no-proxy-fallback',False,'block','v6only.test'),('ipv6-literal-block',False,'block','::1'),('ipv6-domain-recovered-as-ipv4',False,'proxy','::1')]:
  import copy
  c=json.loads((ROOT/'verification/configs'/('fake.json' if fake else 'default.json')).read_text())
  sniffing=c['inbounds'][0].get('sniffing',{})
  c['inbounds']=[{'tag':'tun-in','protocol':'socks','listen':'127.0.0.1','port':0,'settings':{'auth':'noauth'},'sniffing':sniffing},
   {'tag':'dns-test','protocol':'dokodemo-door','listen':'127.0.0.1','port':0,'settings':{'address':'1.1.1.1','port':53,'network':'tcp'}}]
  proxy=c['outbounds'][0];tag=proxy['tag']
  c['outbounds'][0]={'tag':tag,'protocol':'socks','targetStrategy':proxy['targetStrategy'],'streamSettings':{'sockopt':proxy['streamSettings']['sockopt']},'settings':{'servers':[{'address':'127.0.0.1','port':servers[2].server_address[1]}]}}
  c['dns']['servers']=(['fakedns'] if fake else [])+[{'address':f"tcp://127.0.0.1:{servers[1].server_address[1]}",'tag':'dns-in'}]
  # Preserve generated IPv6/DNS policies, replace user/private/default rules only for this local harness.
  c['routing']['rules']=[r for r in c['routing']['rules'] if r.get('ip')==['::/0'] or r.get('port')=='53' or r.get('inboundTag')==['dns-in']]
  c['routing']['rules'].insert(0,{'type':'field','inboundTag':['dns-test'],'outboundTag':'dns-out'})
  c['routing']['rules'].append({'type':'field','network':'tcp,udp','outboundTag':'direct' if target=='direct' else tag})
  for key in ('metrics','stats','policy','observatory','env'):c.pop(key,None)
  c['log']={'loglevel':'info'}
  fixtures.append({'name':name,'fake':fake,'expected':target,'config':c,'sendHost':name!='ipv6-literal-block',**({'destination':destination} if destination else {})})
 with tempfile.TemporaryDirectory(prefix='xray-smoke-') as temp:
  for t in fixtures:
   c=t['config'];a,b=freeport(),freeport();c['inbounds'][0]['port']=a;c['inbounds'][1]['port']=b
   file=Path(temp)/'config.json';file.write_text(json.dumps(c));log=Path(temp)/'core.log'
   with log.open('w') as output:
    proc=subprocess.Popen([BIN,'run','-c',str(file)],stdout=output,stderr=output,env={**os.environ,'XRAY_LOCATION_ASSET':str(ROOT/'app/src/main/assets/xray')})
    try:
     for _ in range(80):
      if proc.poll() is not None:raise RuntimeError(log.read_text())
      try:
       with socket.create_connection(('127.0.0.1',a),timeout=.1):break
      except OSError:time.sleep(.05)
     else:raise RuntimeError('Xray startup timeout')
     ip=dnsquery(b);dnsquery(b,28)
     if t['fake']:assert ip.startswith('198.18.') or ip.startswith('198.19.'),ip
     before=proxy_http;ok=request(a,t.get('destination',ip),t['sendHost']);delta=proxy_http-before
     if t['expected']=='block':assert not ok,(t['name'],log.read_text())
     else:assert ok,(t['name'],log.read_text());assert (delta>0)==(t['expected']=='proxy'),(t['name'],delta,log.read_text())
     assert all(typ==1 for typ in proxy_origin_types), proxy_origin_types
     print('OK',t['name'],'DNS',ip,'AAAA empty; proxy targets IPv4; route',t['expected'],flush=True)
    finally:
     proc.terminate()
     try:proc.wait(timeout=5)
     except subprocess.TimeoutExpired:proc.kill();proc.wait();raise RuntimeError('Xray did not stop gracefully')
 print(f'{len(fixtures)}/{len(fixtures)} local Android-generated IPv4-only config smoke tests passed')
 print('Not tested: Android VpnService, UID callback, device networking/UI or real upstream server.')
finally:
 for s in servers:s.shutdown();s.server_close()
