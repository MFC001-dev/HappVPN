import {test} from "node:test";
import assert from "node:assert/strict";
import {ConfigBuilder} from "../src/core/ConfigBuilder.js";
import {Protocol, ProfileType} from "../src/core/Models.js";
const p:any={id:"p",name:"p",type:ProfileType.LOCAL,nodes:[{name:"n",type:Protocol.VLESS,server:"203.0.113.1",serverPort:443,uuid:"b831381d-6324-4d53-ad4f-8cda48b30811"}]};
const rules=(routingMode:any)=>ConfigBuilder.buildConfigJson(p,{routingMode}).routing.rules;
test("Stats API always routes first",()=>assert.deepEqual(rules("global")[0],{type:"field",inboundTag:["api"],outboundTag:"api"}));
test("global mode has no built-in private bypass",()=>assert.equal(rules("global").length,2));
test("private/LAN bypass never sends the FakeDNS pool direct",()=>{
 for(const mode of ["bypass_private","bypass_lan"]){const ip=rules(mode).find(r=>r.ip && r.outboundTag==="direct")?.ip;assert.ok(ip.includes("10.0.0.0/8"));assert.ok(!ip.includes("198.18.0.0/15"));}
 assert.ok(rules("bypass_lan").find(r=>r.ip && r.outboundTag==="direct").ip.includes("240.0.0.0/4"));
});
test("CN domains and IPs use separate OR rules",()=>{const r=rules("bypass_cn");assert.ok(r.some(r=>r.ip?.includes("geoip:cn")));assert.ok(r.some(r=>r.domain?.includes("geosite:cn")));assert.ok(!r.some(r=>r.domain&&r.ip));});
