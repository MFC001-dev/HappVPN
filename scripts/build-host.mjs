import {execFileSync} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),'..');
fs.mkdirSync(path.join(root,'bin'),{recursive:true});
execFileSync(process.env.GO_BIN || 'go',['build','-trimpath','-ldflags=-s -w -H windowsgui -buildid=','-o',path.join(root,'bin/xray-host.exe'),path.join(root,'native/xray-host/main_windows.go')],
 {cwd:root,stdio:'inherit',env:{...process.env,GOOS:'windows',GOARCH:'amd64',CGO_ENABLED:'0',GOMAXPROCS:'2'}});
console.log('Built xray-host.exe (lifecycle helper only)');
