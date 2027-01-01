//go:build windows

// xray-host is a lifecycle helper, not a network/proxy engine.
// A dedicated hidden console lets Go/Xray receive CTRL_C and run Close(),
// releasing Wintun routes, DNS and WFP. EOF on stdin also stops the core if
// the Electron parent disappears. Never attach to another application's console.
package main

import (
 "bufio"
 "fmt"
 "os"
 "os/exec"
 "path/filepath"
 "strings"
 "syscall"
 "time"
)

var kernel = syscall.NewLazyDLL("kernel32.dll")

func interrupt(pid uint32) error {
 kernel.NewProc("FreeConsole").Call()
 ok, _, err := kernel.NewProc("AttachConsole").Call(uintptr(pid))
 if ok == 0 { return fmt.Errorf("AttachConsole: %v", err) }
 defer kernel.NewProc("FreeConsole").Call()
 // Only this helper ignores CTRL_C; the already-started core handles it.
 ok, _, err = kernel.NewProc("SetConsoleCtrlHandler").Call(0, 1)
 if ok == 0 { return fmt.Errorf("SetConsoleCtrlHandler: %v", err) }
 ok, _, err = kernel.NewProc("GenerateConsoleCtrlEvent").Call(0, 0)
 if ok == 0 { return fmt.Errorf("GenerateConsoleCtrlEvent: %v", err) }
 time.Sleep(100*time.Millisecond)
 return nil
}

func run() int {
 if len(os.Args) != 4 || os.Args[1] != "run" {
  fmt.Fprintln(os.Stderr,"usage: xray-host.exe run <absolute-xray.exe> <absolute-config.json>"); return 2
 }
 exe, config := os.Args[2], os.Args[3]
 if !filepath.IsAbs(exe) || !filepath.IsAbs(config) || !strings.EqualFold(filepath.Base(exe),"xray.exe") {
  fmt.Fprintln(os.Stderr,"host: absolute xray.exe/config paths required"); return 2
 }
 cmd := exec.Command(exe,"run","-c",config)
 // CREATE_NEW_CONSOLE. HideWindow uses SW_HIDE, not DETACHED_PROCESS.
 cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags:0x10, HideWindow:true}
 cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
 if err := cmd.Start(); err != nil { fmt.Fprintln(os.Stderr,"host: start:",err); return 1 }
 fmt.Fprintf(os.Stderr,"host: Xray PID %d, graceful shutdown enabled\n",cmd.Process.Pid)
 done:=make(chan error,1); go func(){ done<-cmd.Wait() }()
 stop:=make(chan struct{},1)
 go func(){ scanner:=bufio.NewScanner(os.Stdin); for scanner.Scan() { if strings.TrimSpace(scanner.Text())=="stop" { break } };stop<-struct{}{} }()
 var err error
 select {
 case err=<-done:
 case <-stop:
  if e:=interrupt(uint32(cmd.Process.Pid));e!=nil { fmt.Fprintln(os.Stderr,"host: graceful signal failed:",e) }
  select { case err=<-done:
  case <-time.After(10*time.Second):
   fmt.Fprintln(os.Stderr,"host: ERROR graceful shutdown timed out; terminating core; inspect adapter/DNS state")
   cmd.Process.Kill(); <-done;return 3
  }
 }
 if err!=nil { fmt.Fprintln(os.Stderr,"host: Xray exit:",err);return 1 }
 return 0
}
func main(){ os.Exit(run()) }
