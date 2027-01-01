// Real pinned Xray parser checks, no interface is created by `run -test`.
import fs from 'node:fs';
import path from 'node:path';
import {execFileSync} from 'node:child_process';
import {ConfigBuilder} from '../src/core/ConfigBuilder.js';
import {Protocol, ProfileType} from '../src/core/Models.js';
const out=path.resolve('verification/configs');fs.mkdirSync(out,{recursive:true});
const node:any={name:'Validation',type:Protocol.VLESS,server:'203.0.113.1',serverPort:443,uuid:'b831381d-6324-4d53-ad4f-8cda48b30811',tls:{enabled:true,serverName:'example.com'}};
const profile:any={id:'p',name:'Validation',type:ProfileType.LOCAL,nodes:[node]};
const cases:Record<string,any>={
 'proxy-default':{},
 'tun-default':{tunnelMode:'tun'},
 'tun-ipv6':{tunnelMode:'tun',enableIPv6:true},
 'tun-fake-apps':{tunnelMode:'tun',fakeIpEnabled:true,splitTunnelEnabled:true,packageMode:'proxy_only',packages:['chrome.exe']},
 'tun-fake-ipv6-sites':{tunnelMode:'tun',fakeIpEnabled:true,enableIPv6:true,splitTunnelEnabled:true,routeRules:[{domainSuffix:['example.com'],target:'direct'}]},
 'tun-bypass-apps':{tunnelMode:'tun',splitTunnelEnabled:true,packageMode:'bypass_only',packages:['steam.exe'],routeRules:[{domain:['example.com'],target:'proxy'}]},
 'tun-default-direct':{tunnelMode:'tun',splitTunnelEnabled:true,splitTunnelDefault:'direct'},
 'tun-default-reject':{tunnelMode:'tun',splitTunnelEnabled:true,splitTunnelDefault:'reject'},
 'tun-cn':{tunnelMode:'tun',routingMode:'bypass_cn'},
 'tun-sites':{tunnelMode:'tun',splitTunnelEnabled:true,routeRules:[{domainKeyword:['ads'],target:'reject'},{port:['443','8000-9000'],protocol:['tls'],target:'direct'},{ipCidr:['10.0.0.0/8'],invert:true,target:'proxy'}]},
 'tun-sharing-auth':{tunnelMode:'tun',httpShareEnabled:true,socksShareEnabled:true,shareUser:'test',sharePassword:'fixture-not-a-secret'},
 'tun-dot':{tunnelMode:'tun',remoteDns:'tls://1.1.1.1'},
 'tun-doh-host':{tunnelMode:'tun',remoteDns:'https://cloudflare-dns.com/dns-query'},
 'tun-local-dns':{tunnelMode:'tun',remoteDns:'local'},
 'tun-metadata':{tunnelMode:'tun',metadata:true},
 'tun-trojan':{tunnelMode:'tun',node:{...node,type:Protocol.TROJAN,password:'fixture',tls:{enabled:true,serverName:'example.com'},transport:{type:'grpc',serviceName:'test'}}},
 'tun-ws-pin':{tunnelMode:'tun',node:{...node,tls:{enabled:true,serverName:'example.com',pinnedPeerCertSha256:'a3'.repeat(32)},transport:{type:'ws',path:'/',headers:{Host:'example.com'}}}},
 'tun-xhttp':{tunnelMode:'tun',node:{...node,tls:{enabled:true,serverName:'example.com'},transport:{type:'xhttp',path:'/x',host:['example.com']}}},
 'tun-legacy-h2':{tunnelMode:'tun',node:{...node,transport:{type:'http',path:'/h2',host:['example.com']}}},
 'tun-ss':{tunnelMode:'tun',node:{...node,type:Protocol.SHADOWSOCKS,method:'aes-128-gcm',password:'fixture'}},
 'proxy-bootstrap-domain':{node:{...node,server:'edge.example.org'}},
 'tun-hy2':{tunnelMode:'tun',node:{...node,type:Protocol.HYSTERIA2,password:'fixture'}},
 'tun-hy2-salamander':{tunnelMode:'tun',node:{...node,type:Protocol.HYSTERIA2,password:'fixture',finalMask:JSON.stringify({udp:[{type:'salamander',settings:{password:'fixture'}}]})}},
 'proxy-http':{node:{...node,type:Protocol.HTTP,username:'fixture',password:'fixture'}},
 'proxy-socks':{node:{...node,type:Protocol.SOCKS,tls:null,username:'fixture',password:'fixture'}},
 'tun-vmess':{tunnelMode:'tun',node:{...node,type:Protocol.VMESS}}
};
let failed=0;
if(!process.env.XRAY_BIN)throw new Error('Set XRAY_BIN to the pinned native Xray 26.11.9 executable');
for(const [name,settings] of Object.entries(cases)){
 const p={...profile,nodes:[settings.node||node],...(settings.metadata?{nodes:[{...node,server:'edge.example.com'}],serverAddressResolveEnabled:true,serverAddressResolveDnsDomain:'https://common.dot.dns.yandex.net/dns-query',serverAddressResolveDnsIp:'77.88.8.8'}:{})};
 const config=ConfigBuilder.buildConfigJson(p,settings);const file=path.join(out,name+'.json');fs.writeFileSync(file,JSON.stringify(config,null,2));
 try{execFileSync(process.env.XRAY_BIN,['run','-test','-c',file],{env:{...process.env,XRAY_LOCATION_ASSET:path.resolve('bin')},stdio:'pipe'});console.log('OK',name);}
 catch(e:any){failed++;console.error('FAIL',name,String(e.stdout||'')+String(e.stderr||''));}
}
console.log(`${Object.keys(cases).length-failed}/${Object.keys(cases).length} native Xray schema checks passed`);process.exitCode=failed?1:0;
