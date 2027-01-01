// Emits loopback integration fixtures, not Windows TUN runtime configurations.
import {ConfigBuilder} from '../src/core/ConfigBuilder.js';
import {Protocol,ProfileType} from '../src/core/Models.js';
const [processName,dnsPort,proxyPort]=process.argv.slice(2);
const p:any={id:'p',name:'p',type:ProfileType.LOCAL,nodes:[{name:'n',type:Protocol.VLESS,server:'203.0.113.1',serverPort:443,uuid:'b831381d-6324-4d53-ad4f-8cda48b30811',tls:{enabled:true,serverName:'example.test'}}]};
const cases:any[]=[
 {name:'real-app-proxy-before-site-direct',fake:false,mode:'proxy_only',selected:true,site:'direct',expected:'proxy'},
 {name:'fake-app-proxy-before-site-direct',fake:true,mode:'proxy_only',selected:true,site:'direct',expected:'proxy'},
 {name:'fake-app-direct-before-site-proxy',fake:true,mode:'bypass_only',selected:true,site:'proxy',expected:'direct'},
 {name:'fake-unselected-site-proxy-before-default-direct',fake:true,mode:'proxy_only',selected:false,site:'proxy',expected:'proxy'},
 {name:'fake-site-block-before-default-direct',fake:true,mode:'proxy_only',selected:false,site:'reject',expected:'block'},
 {name:'fake-unmatched-default-direct',fake:true,mode:'proxy_only',selected:false,site:null,expected:'direct'},
 {name:'real-unmatched-default-direct',fake:false,mode:'all',selected:false,site:null,expected:'direct'},
 {name:'domain-proxy-force-v4',fake:false,mode:'proxy_only',selected:true,site:null,expected:'proxy',destination:'example.test'},
 {name:'domain-no-A-no-proxy-fallback',fake:false,mode:'proxy_only',selected:true,site:null,expected:'block',destination:'v6only.test'},
 {name:'literal-ipv6-rejected',fake:false,mode:'all',selected:false,site:null,expected:'block',destination:'::1'}
];
console.log(JSON.stringify(cases.map(t=>{
 const c=ConfigBuilder.buildConfigJson(p,{tunnelMode:'tun',routingMode:'global',remoteDns:`tcp://127.0.0.1:${dnsPort}`,fakeIpEnabled:t.fake,
  splitTunnelEnabled:true,splitTunnelDefault:'direct' as any,packageMode:t.mode as any,packages:[t.selected?processName:'not-the-client-process'],
  routeRules:t.site?[{domainSuffix:['example.test'],target:t.site as any}]:[]});
 // No TUN exists on this loopback harness. Feed equivalent source/destination sessions through SOCKS.
 const sniffing=c.inbounds[0].sniffing;
 c.inbounds=[{tag:'tun-in',protocol:'socks',listen:'127.0.0.1',port:0,settings:{auth:'noauth'},sniffing},
  {tag:'dns-test',protocol:'dokodemo-door',listen:'127.0.0.1',port:0,settings:{address:'1.1.1.1',port:53,network:'tcp'}}];
 c.routing.rules.unshift({type:'field',inboundTag:['dns-test'],outboundTag:'dns-out'});
 c.outbounds[0]={tag:'proxy',protocol:'socks',targetStrategy:c.outbounds[0].targetStrategy,streamSettings:{sockopt:c.outbounds[0].streamSettings.sockopt},settings:{servers:[{address:'127.0.0.1',port:Number(proxyPort)}]}};
 delete c.api;delete c.stats;delete c.policy;c.log={loglevel:'info'};
 return {...t,config:c};
})));
