import {test} from 'node:test';
import assert from 'node:assert/strict';
import {matchingWindowsXrayPids,windowsXrayProbeScript} from '../src/platform/WindowsProcessProbe.js';
const exe=String.raw`E:\Other\HappVPN\resources\bin\xray.exe`;
test('Windows orphan probe uses enumeration, not missing-name error; explicit success/failure exits',()=>{
 const s=windowsXrayProbeScript(exe);
 assert.match(s,/Get-Process -ErrorAction Stop \| Where-Object/);
 assert.doesNotMatch(s,/Get-Process -Name/);
 assert.match(s,/ProcessName -ieq 'xray'/);
 assert.ok(s.includes(`Path -ieq '${exe}'`));
 assert.match(s,/exit 0.*catch.*exit 1/);
 assert.doesNotMatch(s,/SilentlyContinue|taskkill|Stop-Process/);
});
test('Windows orphan probe treats successful empty process list as normal',async()=>{
 assert.deepEqual(await matchingWindowsXrayPids(exe,async()=>({stdout:''})),[]);
 assert.deepEqual(await matchingWindowsXrayPids(exe,async()=>({stdout:'\r\n  '})),[]);
});
test('Windows orphan probe returns matching PID(s), keeping duplicate-instance guard',async()=>{
 assert.deepEqual(await matchingWindowsXrayPids(exe,async()=>({stdout:'123\r\n456\r\n'})),[123,456]);
});
test('Windows orphan probe preserves actual failures, including exit code 1, instead of assuming absence',async()=>{
 const failure=Object.assign(new Error('Command failed'),{code:1,stderr:'Access denied'});
 await assert.rejects(()=>matchingWindowsXrayPids(exe,async()=>{throw failure}),/Access denied/);
 await assert.rejects(()=>matchingWindowsXrayPids(exe,async()=>{throw new Error('spawn powershell.exe ENOENT')}),/ENOENT/);
});
test('Windows orphan probe safely quotes apostrophes in installation paths and rejects malformed PIDs',async()=>{
 assert.ok(windowsXrayProbeScript(String.raw`E:\O'Brien\xray.exe`).includes(String.raw`E:\O''Brien\xray.exe`));
 for(const text of ['warning text','0','-1','123;456']) await assert.rejects(()=>matchingWindowsXrayPids(exe,async()=>({stdout:text})),/некорректный ответ/);
});
