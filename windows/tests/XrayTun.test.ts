import {test} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import net from 'node:net';
import {EventEmitter} from 'node:events';
import {ConfigBuilder as C} from '../src/core/ConfigBuilder.js';
import {XrayService, VpnState} from '../src/platform/XrayService.js';
import {VpnManager} from '../src/platform/VpnManager.js';
import {Protocol, ProfileType} from '../src/core/Models.js';
const p:any={id:'p',name:'p',type:ProfileType.LOCAL,nodes:[{name:'a',type:Protocol.VLESS,server:'203.0.113.1',serverPort:443,uuid:'b831381d-6324-4d53-ad4f-8cda48b30811',tls:{enabled:true,serverName:'example.com'}}]};
const cfg=(s:any={})=>C.buildConfigJson(p,{tunnelMode:'tun',routingMode:'global',...s});
const rules=(s:any={})=>cfg(s).routing.rules;
const split={splitTunnelEnabled:true,packageMode:'proxy_only',packages:['chrome.exe'],routeRules:[{domainSuffix:['example.com'],target:'proxy'}]};
test('both modes use one Xray; TUN configuration has native inbound and no foreign schema',()=>{
 assert.equal(new VpnManager().engineName({tunnelMode:'tun'}),'xray');
 const c=cfg();assert.equal(c.inbounds[0].protocol,'tun');assert.ok(!('route' in c));assert.ok(!JSON.stringify(c).includes('process_name'));
 assert.equal(c.inbounds[0].settings.autoOutboundsInterface,'auto');assert.deepEqual(c.inbounds[0].settings.autoSystemRoutingTable,['0.0.0.0/0']);
 assert.equal(c.inbounds[0].settings.name,undefined);assert.equal(c.inbounds[0].settings.interface_name,undefined);
});
test('DNS and UDP443 guard precede apps; apps precede sites; proxy-only defaults direct',()=>{
 const r=rules(split),a=r.findIndex(r=>r.process),d=r.findIndex(r=>r.port==='53'),q=r.findIndex(r=>r.network==='udp'&&r.port==='443'),site=r.findIndex(r=>r.domain);
 assert.ok(d<a&&q<a&&a<site);assert.deepEqual(r[a].inboundTag,['tun-in']);assert.deepEqual(r[a].process,['chrome.exe']);assert.equal(r[a].outboundTag,'proxy');assert.equal(r.at(-1).outboundTag,'direct');
});
test('selected bypass apps direct, sites then chosen proxy default',()=>{
 const r=rules({...split,packageMode:'bypass_only'});assert.equal(r.find(r=>r.process).outboundTag,'direct');assert.equal(r.find(r=>r.domain).outboundTag,'proxy');assert.equal(r.at(-1).domain[0],'domain:example.com');
});
test('empty/ALL app policy never invents a direct catch-all',()=>{
 for(const settings of [{packages:[]},{packageMode:'all'}]){const r=rules({...split,...settings});assert.ok(!r.some(r=>r.process));assert.ok(!r.some(r=>r.network==='tcp,udp'&&r.outboundTag==='direct'));}
});
test('split master OFF ignores apps/sites/default but retains input data',()=>{
 const s={...split,splitTunnelEnabled:false,splitTunnelDefault:'direct'};const r=rules(s);assert.ok(!r.some(r=>r.process||r.domain));assert.ok(!r.some(r=>r.network==='tcp,udp'));assert.equal(s.packages.length,1);
});
test('explicit direct/reject default works with ALL; reject outbound exists',()=>{
 for(const target of ['direct','reject']){const c=cfg({splitTunnelEnabled:true,splitTunnelDefault:target});assert.equal(c.routing.rules.at(-1).outboundTag,target==='reject'?'block':target);assert.ok(c.outbounds.some(o=>o.tag==='block'));}
});
test('private bypass comes after sites and never bypasses fake pool',()=>{
 const r=rules({...split,routingMode:'bypass_private'});assert.ok(r.findIndex(r=>r.domain)<r.findIndex(r=>r.ip?.includes('10.0.0.0/8')));assert.ok(!r.some(r=>r.ip?.includes('198.18.0.0/15')));
});
test('FakeDNS with app policy is emitted, no Android-style rejection',()=>{
 const c=cfg({...split,fakeIpEnabled:true});assert.ok(c.fakedns.length);assert.equal(c.inbounds[0].sniffing.routeOnly,false);assert.ok(c.inbounds[0].sniffing.destOverride.includes('fakedns'));assert.equal(c.routing.domainStrategy,'IPOnDemand');assert.equal(c.outbounds.find(o=>o.tag==='direct').settings.domainStrategy,'ForceIPv4');
});
test('ordinary sniff retains original address; site policies force HTTP/TLS when old sniff toggle is off',()=>{
 const c=cfg({...split,sniffEnabled:false});assert.equal(c.inbounds[0].sniffing.routeOnly,true);assert.deepEqual(c.inbounds[0].sniffing.destOverride,['http','tls']);
 assert.ok(!cfg().inbounds[0].sniffing.destOverride.includes('bittorrent'));
});
test('remote bare-IP DNS becomes DoH with dedicated proxy routing; bootstrap stays direct',()=>{
 const c=cfg({remoteDns:'1.1.1.1'});assert.equal(c.dns.servers.at(-1).address,'https://1.1.1.1/dns-query');assert.equal(c.routing.rules.find(r=>r.inboundTag?.includes('dns-remote')).outboundTag,'proxy');assert.equal(c.routing.rules.find(r=>r.inboundTag?.includes('dns-bootstrap')).outboundTag,'direct');
});
test('proxy and DoH endpoint names bypass FakeDNS, real answers remain available internally',()=>{
 const profile={...p,nodes:[{...p.nodes[0],server:'edge.example.com'}]};const c=C.buildConfigJson(profile,{tunnelMode:'tun',fakeIpEnabled:true,remoteDns:'https://dns.example.org/dns-query'});
 assert.deepEqual(c.dns.servers[0].domains,['full:edge.example.com','full:dns.example.org']);assert.equal(c.dns.servers[2].finalQuery,true);assert.equal(c.dns.servers[3],'fakedns');assert.ok(c.dns.servers[4].address.startsWith('https://'));
});
test('IPv4-only gives AAAA empty response and ignores legacy IPv6 preference',()=>{
 const c=cfg();assert.ok(c.routing.rules.some(r=>r.ip?.includes('::/0')&&r.outboundTag==='block'));assert.equal(c.outbounds.find(o=>o.tag==='dns-out').settings.rules[0].qType,'28');
 const v=cfg({enableIPv6:true,fakeIpEnabled:true});assert.equal(v.fakedns.length,1);assert.ok(v.routing.rules.some(r=>r.ip?.includes('::/0')));
});
test('sharing is opt-in, health is always loopback and forced proxy',()=>{
 const c=cfg();assert.ok(!c.inbounds.some(i=>i.tag==='http-in'||i.tag==='socks-in'));assert.equal(c.inbounds.find(i=>i.tag==='health-in').listen,'127.0.0.1');assert.equal(c.routing.rules.find(r=>r.inboundTag?.includes('health-in')).outboundTag,'proxy');
 const s=cfg({httpShareEnabled:true,socksShareEnabled:true,shareUser:'u',sharePassword:'fixture'});assert.equal(s.inbounds.find(i=>i.tag==='socks-in').settings.auth,'password');assert.deepEqual(s.inbounds.find(i=>i.tag==='http-in').settings.accounts,[{user:'u',pass:'fixture'}]);
});
test('CN OR rules, builtin geodata tags and unsupported .srs do not silently change meaning',()=>{
 const r=rules({...split,routingMode:'bypass_cn'});assert.ok(r.some(r=>r.domain?.includes('geosite:cn')));assert.ok(r.some(r=>r.ip?.includes('geoip:cn')));assert.ok(!r.some(r=>r.domain&&r.ip));
 assert.equal(C.routeRuleToXrayField({ruleSet:['geosite-cn']}).domain[0],'geosite:cn');
 assert.throws(()=>C.routeRuleToXrayField({ruleSet:['custom-srs']}),/не поддерживается/);
});
test('supported inversion is explicit !CIDR; unsupported inversion fails closed',()=>{
 assert.deepEqual(C.routeRuleToXrayField({ipCidr:['10.0.0.0/8'],invert:true}).ip,['!10.0.0.0/8']);
 assert.throws(()=>C.routeRuleToXrayField({domainSuffix:['example.com'],invert:true}),/инверсию/);
});
test('MTU clamped for Xray, stored addresses preserved and malformed CIDR rejected',()=>{
 const c=cfg({mtu:9000});assert.equal(c.inbounds[0].settings.mtu,1500);assert.deepEqual(c.inbounds[0].settings.gateway,['172.19.0.1/30']);assert.throws(()=>cfg({tunAddress4:'bad/30'}),/Некорректный/);
});
test('certificate pin, Reality, finalmask and exact node identity survive TUN',()=>{
 const n={...p.nodes[0],name:'same',tls:{enabled:true,serverName:'example.com',pinnedPeerCertSha256:'a3'.repeat(32)}};
 const c=C.buildConfigJson({...p,nodes:[n]},{tunnelMode:'tun'});assert.equal(c.outbounds[0].streamSettings.tlsSettings.pinnedPeerCertSha256,'a3'.repeat(32));
 const reality={...n,tls:{enabled:true,serverName:'example.com',reality:{enabled:true,publicKey:'1hQ53m1upI1JUCR_ap6_Gmr4aZ4XnyR2EanX8WyaAfc',shortId:'01'}},finalMask:'{"tcp":[]}' };
 const r=C.buildConfigJson({...p,nodes:[reality]},{tunnelMode:'tun'});assert.equal(r.outbounds[0].streamSettings.security,'reality');assert.deepEqual(r.outbounds[0].streamSettings.finalmask,{tcp:[]});
});
test('free-port allocation respects reserved sharing/API ports and rejects invalid ones',async()=>{
 const svc:any=Object.create(XrayService.prototype);const server=net.createServer();await new Promise<void>(r=>server.listen(0,'127.0.0.1',r));const port=(server.address() as net.AddressInfo).port;
 try{const found=await svc.findFreePort(port,new Set([port+1]));assert.notEqual(found,port);assert.notEqual(found,port+1);await assert.rejects(()=>svc.findFreePort(65536));}finally{server.close();}
});
test('helper stop protocol is graceful, awaited, idempotent and never calls taskkill',async()=>{
 const svc:any=new XrayService();const child:any=new EventEmitter();Object.assign(child,{pid:123,exitCode:null,signalCode:null});let stops=0;
 child.stdin={end:(line:string)=>{assert.equal(line,'stop\n');stops++;setTimeout(()=>{child.exitCode=0;child.emit('exit',0,null);},5)}};
 child.kill=()=>assert.fail('Windows helper must not be killed');Object.assign(svc,{state:VpnState.CONNECTED,process:child,helperUsed:true,proxyOwned:false});
 await Promise.all([svc.stop(),svc.stop()]);assert.equal(stops,1);assert.equal(svc.getState(),VpnState.DISCONNECTED);
});
test('manager serializes start/stop and never auto-falls back from a broken TUN',async()=>{
 const m:any=new VpnManager();const events:string[]=[];
 m.xray={getState:()=>VpnState.DISCONNECTED,start:async()=>{events.push('start');await new Promise(r=>setTimeout(r,5));events.push('started');},stop:async()=>{events.push('stop');}};
 await Promise.all([m.start(p,{tunnelMode:'tun'}),m.stop()]);assert.deepEqual(events,['start','started','stop']);
 m.xray.start=async()=>{throw new Error('fixture TUN fail')};await assert.rejects(()=>m.start(p,{tunnelMode:'tun'}),/fixture/);assert.equal(m.isProxyFallback(),false);
});
test('packaging allowlist contains one proxy core and both license files, not legacy engines',()=>{
 const pkg=JSON.parse(fs.readFileSync('package.json','utf8'));const filter=pkg.build.extraResources[0].filter;assert.ok(filter.includes('xray.exe'));assert.ok(filter.includes('xray-host.exe'));assert.ok(!filter.includes('**/*'));assert.ok(!fs.existsSync('src/platform/SingboxService.ts'));assert.ok(!fs.existsSync('scripts/fetch-singbox.mjs'));
 const host=fs.readFileSync('native/xray-host/main_windows.go','utf8');assert.match(host,/GenerateConsoleCtrlEvent/);assert.match(host,/AttachConsole/);assert.match(host,/os.Stdin/);assert.doesNotMatch(host,/net\/http|net\.Listen|net\.Dial/);
 const main=fs.readFileSync('src/electron/main.ts','utf8');assert.match(main,/event.preventDefault\(\)/);assert.match(main,/quitCleanupDone/);
});
