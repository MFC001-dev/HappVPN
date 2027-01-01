import {test} from 'node:test';
import assert from 'node:assert/strict';
import {ConfigBuilder} from '../src/core/ConfigBuilder.js';
import {Protocol,ProfileType} from '../src/core/Models.js';
const profile:any={id:'p',name:'p',type:ProfileType.LOCAL,nodes:[{name:'n',type:Protocol.VLESS,server:'edge.example.com',serverPort:443,uuid:'b831381d-6324-4d53-ad4f-8cda48b30811',tls:{enabled:true,serverName:'example.com'}}]};
const build=(settings:any={},p=profile)=>ConfigBuilder.buildConfigJson(p,settings);
test('IPv4-only TUN has no IPv6 address, route, or fake pool even with imported enabled flag',()=>{
 const s:any={tunnelMode:'tun',enableIPv6:true,fakeIpEnabled:true,tunAddress6:'invalid-but-unused'};
 const c=build(s),tun=c.inbounds.find((i:any)=>i.protocol==='tun');
 assert.deepEqual(tun.settings.gateway,['172.19.0.1/30']);
 assert.deepEqual(tun.settings.autoSystemRoutingTable,['0.0.0.0/0']);
 assert.deepEqual(c.fakedns.map((f:any)=>f.ipPool),['198.18.0.0/15']);
 assert.equal(s.enableIPv6,true);assert.equal(s.tunAddress6,'invalid-but-unused');
});
test('IPv4-only resolves server, proxied target and direct target without IPv6 fallback in both modes',()=>{
 for(const tunnelMode of ['tun','system_proxy']) {
  const c=build({tunnelMode,enableIPv6:true});
  const proxy=c.outbounds.find((o:any)=>o.tag==='proxy');
  assert.equal(proxy.targetStrategy,'ForceIPv4');
  assert.equal(proxy.streamSettings.sockopt.domainStrategy,'ForceIPv4');
  assert.equal(c.outbounds.find((o:any)=>o.tag==='direct').settings.domainStrategy,'ForceIPv4');
  assert.equal(c.dns.queryStrategy,'UseIPv4');
 }
});
test('IPv6 literal guard precedes selected-app and site rules in both modes',()=>{
 for(const tunnelMode of ['tun','system_proxy']) {
  const c=build({tunnelMode,splitTunnelEnabled:true,packageMode:'proxy_only',packages:['browser.exe'],routeRules:[{domainSuffix:['example.com'],target:'proxy'}]});
  assert.deepEqual(c.routing.rules[1],{type:'field',ip:['::/0'],outboundTag:'block'});
  assert.ok(c.routing.rules.findIndex((r:any)=>r.domain)>1);
  assert.ok(c.outbounds.some((o:any)=>o.tag==='block'));
 }
});
test('IPv4-only DNS returns empty AAAA and has no IPv6 FakeDNS pool',()=>{
 const c=build({tunnelMode:'tun',enableIPv6:true,fakeIpEnabled:true});
 assert.deepEqual(c.outbounds.find((o:any)=>o.tag==='dns-out').settings.rules[0],{action:'return',qType:'28',rCode:0});
 assert.equal(c.dns.queryStrategy,'UseIPv4');assert.equal(c.fakedns.length,1);
});
test('IPv4-only rejects an explicitly IPv6 server instead of silently changing subscription',()=>{
 for(const server of ['2001:db8::1','[2001:db8::1]']) {
  const p={...profile,nodes:[{...profile.nodes[0],server}]};
  assert.throws(()=>build({},p),/IPv4-only.*сервер/);
  assert.equal(p.nodes[0].server,server);
 }
});
test('IPv4-only rejects explicit IPv6 DNS/metadata endpoints, accepts IPv4 and names',()=>{
 for(const s of [{remoteDns:'2001:db8::53'},{remoteDns:'https://[2001:db8::53]/dns-query'},{bootstrapDns:'2001:db8::53'}]) assert.throws(()=>build({tunnelMode:'tun',...s}),/IPv4-only.*DNS/);
 assert.throws(()=>build({}, {...profile,serverAddressResolveEnabled:true,serverAddressResolveDnsIp:'2001:db8::53'}),/IPv4-only.*DNS/);
 assert.doesNotThrow(()=>build({tunnelMode:'tun',remoteDns:'https://dns.example.com/dns-query',bootstrapDns:'1.1.1.1'}));
});
test('IPv4-only TUN rejects an IPv6 address in the IPv4 field',()=>{
 assert.throws(()=>build({tunnelMode:'tun',tunAddress4:'fdfe::1/64'}),/Некорректный адрес TUN/);
});
