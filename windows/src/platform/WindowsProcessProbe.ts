import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
const execFileAsync=promisify(execFile);
export type ProcessProbeRunner=(script:string)=>Promise<{stdout:string}>;

/** Enumerate first: Get-Process -Name xray makes absence a PowerShell error. */
export function windowsXrayProbeScript(executablePath:string):string {
  const exe=executablePath.replace(/'/g,"''");
  return `$ErrorActionPreference = 'Stop'; try { Get-Process -ErrorAction Stop | Where-Object { $_.ProcessName -ieq 'xray' -and $_.Path -and ($_.Path -ieq '${exe}') } | Select-Object -ExpandProperty Id; exit 0 } catch { [Console]::Error.WriteLine($_.Exception.Message); exit 1 }`;
}

/** Empty success is normal; actual PowerShell failures are never ignored. */
export async function matchingWindowsXrayPids(executablePath:string,run:ProcessProbeRunner=async(script)=>{
  const {stdout}=await execFileAsync('powershell.exe',['-NoProfile','-NonInteractive','-Command',script],{timeout:8000,windowsHide:true});
  return {stdout};
}):Promise<number[]> {
  let stdout:string;
  try { ({stdout}=await run(windowsXrayProbeScript(executablePath))); }
  catch(error:any) {
    const details=String(error.stderr||error.message||error).trim();
    throw new Error(`Не удалось проверить уже запущенный Xray: ${details}`);
  }
  const text=stdout.trim();
  if(!text)return [];
  const ids=text.split(/\s+/);
  if(ids.some(id=>!/^\d+$/.test(id)||!Number.isSafeInteger(Number(id))||Number(id)<=0)) {
    throw new Error('Не удалось проверить уже запущенный Xray: некорректный ответ PowerShell.');
  }
  return ids.map(Number);
}
