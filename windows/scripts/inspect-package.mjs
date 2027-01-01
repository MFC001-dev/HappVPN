import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
const require=createRequire(import.meta.url), asar=require('@electron/asar');
const root=path.resolve('dist/win-unpacked'), resources=path.join(root,'resources');
const files=asar.listPackage(path.join(resources,'app.asar'));
assert(!files.some(f=>/SingboxService|\/Routing\.js$|sing-box\.exe|store\.json|\/data\//i.test(f)),'unexpected legacy/private package member');
const pkg=JSON.parse(asar.extractFile(path.join(resources,'app.asar'),'package.json').toString());
assert.equal(pkg.version,'1.0.43');
const ui=asar.extractFile(path.join(resources,'app.asar'),'dist/src/ui/app.js').toString();
assert.match(ui,/splitTunnelDefault: document.getElementById\("settingSplitDefault"\).value/);
assert.match(ui,/\.\.\.original/);
const probe=asar.extractFile(path.join(resources,'app.asar'),'dist/src/platform/WindowsProcessProbe.js').toString();
assert.match(probe,/Get-Process -ErrorAction Stop \| Where-Object/);
assert.doesNotMatch(probe,/Get-Process -Name 'xray'/);
assert.match(probe,/exit 0.*catch.*exit 1/);
const service=asar.extractFile(path.join(resources,'app.asar'),'dist/src/platform/XrayService.js').toString();
assert.match(service,/await matchingWindowsXrayPids/);
console.log('OK process-probe hotfix retained in actual app.asar');
const builder=asar.extractFile(path.join(resources,'app.asar'),'dist/src/core/ConfigBuilder.js').toString();
assert.match(builder,/enableIPv6: false/);
assert.match(builder,/autoSystemRoutingTable: \["0.0.0.0\/0"\]/);
assert.match(builder,/targetStrategy: "ForceIPv4"/);
assert.match(builder,/domainStrategy: "ForceIPv4"/);
const page=asar.extractFile(path.join(resources,'app.asar'),'dist/src/ui/index.html').toString();
assert.match(page,/IPv4-only/);
console.log('OK IPv4-only enforcement + IPv4 TUN routes + UI label in actual app.asar');
console.log('OK app.asar version, current UI, no old engine modules/private store');
const expected=['XRAY-LICENSE.txt','WINTUN-LICENSE.txt','cores.json','geoip.dat','geosite.dat','wintun.dll','xray-host.exe','xray.exe'].sort();
const bin=path.join(resources,'bin');
assert.deepEqual(fs.readdirSync(bin).sort(),expected);
const manifest=JSON.parse(fs.readFileSync(path.join(bin,'cores.json'),'utf8'));
for(const [name,digest] of Object.entries(manifest.sha256)){
 const actual=crypto.createHash('sha256').update(fs.readFileSync(path.join(bin,name))).digest('hex');
 assert.equal(actual,digest);console.log('OK SHA256',name,actual);
}
for(const exe of ['HappVPN.exe','resources/bin/xray.exe','resources/bin/xray-host.exe']){
 const data=fs.readFileSync(path.join(root,exe));assert.equal(data.subarray(0,2).toString(),'MZ');
 const offset=data.readUInt32LE(0x3c);assert.equal(data.readUInt16LE(offset+4),0x8664);console.log('OK Windows amd64 PE',exe);
}
console.log('OK exact Xray-only resources allowlist; Wintun/helper are not secondary proxy engines');
