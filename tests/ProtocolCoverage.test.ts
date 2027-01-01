import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ConfigBuilder as C } from '../src/core/ConfigBuilder.js';
import { Protocol, ProfileType } from '../src/core/Models.js';
import { ShareLinkParser as P } from '../src/core/ShareLinkParser.js';
import { ShareLinkEncoder as E } from '../src/core/ShareLinkEncoder.js';
import { SubscriptionParser as S } from '../src/core/SubscriptionParser.js';

test('hy2 and hysteria2 links become native Xray Hysteria v2, preserve auth and TLS', () => {
  for (const scheme of ['hy2', 'hysteria2']) {
    const n = P.parse(`${scheme}://test%2Bauth@edge.example.org:443/?sni=host.example.org#Hy2`);
    assert.equal(n.type, Protocol.HYSTERIA2);
    assert.equal(n.password, 'test+auth');
    const o = C.outboundFor(n);
    assert.equal(o.protocol, 'hysteria');
    assert.deepEqual(o.settings,{version:2,address:'edge.example.org',port:443});
    assert.deepEqual(o.streamSettings.hysteriaSettings,{version:2,auth:'test+auth'});
    assert.equal(o.streamSettings.tlsSettings.serverName,'host.example.org');
    assert.equal(P.parse(E.encode(n)).password,n.password);
    assert.equal(S.parse(JSON.stringify({outbounds:[o]})).nodes[0].password,n.password);
    const c=C.buildConfigJson({id:'p',name:'p',type:ProfileType.LOCAL,nodes:[n]}, {tunnelMode:'tun'} as any);
    assert.ok(!c.routing.rules.some((r:any)=>r.network==='udp'&&r.port==='443'));
  }
  assert.equal(P.tryParse('hysteria://test@edge.example.org:443'),null);
  assert.equal(P.tryParse('hy2://test@edge.example.org:443?obfs=salamander'),null);
});
test('HTTP, HTTPS and SOCKS5 preserve optional credentials and TLS', () => {
  for (const scheme of ['http','https','socks5']) {
    const n=P.parse(`${scheme}://user:p%40ss@edge.example.org:1234#Proxy`);
    const o=C.outboundFor(n);
    assert.equal(o.protocol, scheme==='socks5'?'socks':'http');
    assert.equal(o.settings.user,'user');assert.equal(o.settings.pass,'p@ss');
    assert.equal(o.streamSettings.security,scheme==='https'?'tls':undefined);
    assert.equal(P.parse(E.encode(n)).password,'p@ss');
    assert.equal(S.parse(JSON.stringify({outbounds:[o]})).nodes[0].username,'user');
  }
});
test('XHTTP aliases and explicit mode survive links and JSON',()=>{
  const n=P.parse('vless://b831381d-6324-4d53-ad4f-8cda48b30811@edge.example.org:443?type=httpx&mode=packet-up&path=%2Fx&security=tls#XHTTP');
  const o=C.outboundFor(n);
  assert.equal(o.streamSettings.network,'xhttp');
  assert.equal(o.streamSettings.xhttpSettings.mode,'packet-up');
  assert.equal(P.parse(E.encode(n)).transport?.mode,'packet-up');
  assert.equal(S.parse(JSON.stringify({outbounds:[o]})).nodes[0].transport?.mode,'packet-up');
});

test('Shadowsocks SIP002 and legacy full base64 links', () => {
  const legacy=Buffer.from('aes-128-gcm:fixture@edge.example.org:8388').toString('base64');
  assert.equal(P.parse(`ss://${legacy}#SS`).password,'fixture');
  assert.equal(P.parse('ss://aes-128-gcm:p%40ss@edge.example.org:8388#SS').password,'p@ss');
});

test('Hysteria2 Salamander parameters reach Xray and survive export',()=>{
 const n=P.parse('hy2://auth@edge.example.org:443?obfs=salamander&obfs-password=fixture');
 assert.equal(C.outboundFor(n).streamSettings.finalmask.udp[0].settings.password,'fixture');
 assert.equal(P.parse(E.encode(n)).finalMask,n.finalMask);
});
