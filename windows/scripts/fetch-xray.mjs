// Pinned official artifacts only. No other proxy core is downloaded or packaged.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
const ROOT=path.resolve(path.dirname(fileURLToPath(import.meta.url)),'..');
const BIN=path.join(ROOT,'bin');
const sha=b=>crypto.createHash('sha256').update(b).digest('hex');
const expected={
 'xray.exe':'1ca7a2cf61ba2c5d20b21a80d405b57933939751081cb289f07bd8ddf7cc3185',
 'wintun.dll':'e5da8447dc2c320edc0fc52fa01885c103de8c118481f683643cacc3220dafce'
};
const valid=n=>fs.existsSync(path.join(BIN,n))&&sha(fs.readFileSync(path.join(BIN,n)))===expected[n];
async function download(url,dest,digest){
 const r=await fetch(url);if(!r.ok)throw new Error(`HTTP ${r.status}: ${url}`);
 const b=Buffer.from(await r.arrayBuffer());if(sha(b)!==digest)throw new Error(`SHA256 mismatch: ${url}`);fs.writeFileSync(dest,b);
}
function unpack(zip,dir){
 fs.mkdirSync(dir,{recursive:true});
 if(os.platform()==='win32')execFileSync('powershell.exe',['-NoProfile','-NonInteractive','-Command',`Expand-Archive -LiteralPath '${zip.replaceAll("'","''")}' -DestinationPath '${dir.replaceAll("'","''")}' -Force`]);
 else execFileSync('unzip',['-oq',zip,'-d',dir]);
}
fs.mkdirSync(BIN,{recursive:true});
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),'happ-xray-'));
try{
 if(!valid('xray.exe')||!fs.existsSync(path.join(BIN,'XRAY-LICENSE.txt'))||!fs.existsSync(path.join(BIN,'geoip.dat'))||!fs.existsSync(path.join(BIN,'geosite.dat'))){
  const zip=path.join(tmp,'xray.zip');await download('https://github.com/XTLS/Xray-core/releases/download/v26.11.9/Xray-windows-64.zip',zip,'1262522266337b824f07beb8e1375786b437683b3890105469088f8e17e0a69d');
  const out=path.join(tmp,'xray');unpack(zip,out);
  for(const n of ['xray.exe','geoip.dat','geosite.dat'])fs.copyFileSync(path.join(out,n),path.join(BIN,n));
  fs.copyFileSync(path.join(out,'LICENSE'),path.join(BIN,'XRAY-LICENSE.txt'));
 }
 if(!valid('wintun.dll')||!fs.existsSync(path.join(BIN,'WINTUN-LICENSE.txt'))){
  const zip=path.join(tmp,'wintun.zip');await download('https://www.wintun.net/builds/wintun-0.14.1.zip',zip,'07c256185d6ee3652e09fa55c0b673e2624b565e02c4b9091c79ca7d2f24ef51');
  const out=path.join(tmp,'wt');unpack(zip,out);fs.copyFileSync(path.join(out,'wintun/bin/amd64/wintun.dll'),path.join(BIN,'wintun.dll'));
  fs.copyFileSync(path.join(out,'wintun/LICENSE.txt'),path.join(BIN,'WINTUN-LICENSE.txt'));
 }
 for(const n of Object.keys(expected))if(!valid(n))throw new Error(`Invalid pinned binary ${n}`);
 if(!fs.existsSync(path.join(BIN,'xray-host.exe')))execFileSync(process.execPath,[path.join(ROOT,'scripts/build-host.mjs')],{stdio:'inherit'});
 const files=Object.fromEntries(['xray.exe','xray-host.exe','wintun.dll','geoip.dat','geosite.dat'].map(n=>[n,sha(fs.readFileSync(path.join(BIN,n)))]));
 fs.writeFileSync(path.join(BIN,'cores.json'),JSON.stringify({core:'Xray',version:'26.11.9',commit:'676eaf6',host:'lifecycle helper, no network engine',sha256:files},null,2)+'\n');
 console.log('Xray-only artifacts verified. Wintun driver + lifecycle helper; no second core.');
}finally{fs.rmSync(tmp,{recursive:true,force:true});}
