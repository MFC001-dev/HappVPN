import {test} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
const source=fs.readFileSync(new URL('../src/ui/app.js',import.meta.url),'utf8');
const html=fs.readFileSync(new URL('../src/ui/index.html',import.meta.url),'utf8');
const reader=source.slice(source.indexOf('  function readSiteRules()'),source.indexOf('\n  document.getElementById("btnAddSiteRule")'));
function read(original:any[], values:Record<string,any>){
 const row={dataset:{index:'0'},querySelector:(selector:string)=>{
  const key=selector.match(/data-key="(.*?)"/)?.[1]||'';
  return {value:values[key]||'',checked:key==='enabled'};
 }};
 const context=vm.createContext({siteRules:original,document:{querySelectorAll:()=>[row]}});
 return JSON.parse(JSON.stringify(vm.runInContext(reader+'\nreadSiteRules()',context)));
}
test('UI keeps hidden rule-set and future matchers on site edits',()=>{
 const result=read([{ruleSet:['existing-set'],futureMatcher:['kept']}],{domains:'new.example',target:'direct'});
 assert.deepEqual(result[0].ruleSet,['existing-set']);
 assert.deepEqual(result[0].futureMatcher,['kept']);
 assert.deepEqual(result[0].domainSuffix,['new.example']);
 assert.equal(result[0].target,'direct');
});
test('UI retains IP-only and rule-set-only rules',()=>{
 assert.deepEqual(read([],{ipCidr:'10.0.0.0/8, 192.0.2.1',target:'reject'})[0].ipCidr,['10.0.0.0/8','192.0.2.1']);
 assert.equal(read([{ruleSet:['only-set']}],{}).length,1);
});
test('UI exposes and persists default action and ordering',()=>{
 assert.match(html,/id="settingSplitDefault"/);
 assert.match(source,/splitTunnelDefault: document.getElementById\("settingSplitDefault"\).value/);
 assert.match(source,/settingSplitDefault"\).value = s.splitTunnelDefault/);
 assert.match(source,/siteRules.splice\(to, 0, siteRules.splice\(from, 1\)\[0\]\)/);
});
