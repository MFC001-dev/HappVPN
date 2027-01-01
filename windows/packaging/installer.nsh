; User data is preserved for upgrades AND uninstall. No wildcard deletion.
!macro customInstall
  CreateDirectory "$INSTDIR\data"
  ; Only user-approved, application-specific outbound Windows Firewall rules.
  IfSilent happFirewallDone
  MessageBox MB_YESNO|MB_DEFBUTTON2 "Allow HappVPN and Xray outbound network connections in Windows Firewall? This does not disable antivirus, change existing block rules, or open inbound ports." IDNO happFirewallDone
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall delete rule name="HappVPN outbound (app)" dir=out program="$INSTDIR\HappVPN.exe"'
  Pop $0
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall delete rule name="HappVPN outbound (core)" dir=out program="$INSTDIR\resources\bin\xray.exe"'
  Pop $0
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall add rule name="HappVPN outbound (app)" dir=out action=allow program="$INSTDIR\HappVPN.exe" enable=yes profile=any'
  Pop $0
  StrCmp $0 "0" +2
  MessageBox MB_OK|MB_ICONEXCLAMATION "HappVPN: Windows Firewall did not accept the app rule. Check your administrator policy."
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall add rule name="HappVPN outbound (core)" dir=out action=allow program="$INSTDIR\resources\bin\xray.exe" enable=yes profile=any'
  Pop $0
  StrCmp $0 "0" +2
  MessageBox MB_OK|MB_ICONEXCLAMATION "HappVPN: Windows Firewall did not accept the core rule. Check your administrator policy."
  happFirewallDone:
!macroend

!macro customRemoveFiles
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall delete rule name="HappVPN outbound (app)" dir=out program="$INSTDIR\HappVPN.exe"'
  Pop $0
  nsExec::ExecToLog '$SYSDIR\netsh.exe advfirewall firewall delete rule name="HappVPN outbound (core)" dir=out program="$INSTDIR\resources\bin\xray.exe"'
  Pop $0
  Delete "$INSTDIR\HappVPN.exe"
  Delete "$INSTDIR\LICENSE.electron.txt"
  Delete "$INSTDIR\LICENSES.chromium.html"
  Delete "$INSTDIR\chrome_100_percent.pak"
  Delete "$INSTDIR\chrome_200_percent.pak"
  Delete "$INSTDIR\d3dcompiler_47.dll"
  Delete "$INSTDIR\dxcompiler.dll"
  Delete "$INSTDIR\dxil.dll"
  Delete "$INSTDIR\ffmpeg.dll"
  Delete "$INSTDIR\icudtl.dat"
  Delete "$INSTDIR\libEGL.dll"
  Delete "$INSTDIR\libGLESv2.dll"
  Delete "$INSTDIR\resources.pak"
  Delete "$INSTDIR\snapshot_blob.bin"
  Delete "$INSTDIR\v8_context_snapshot.bin"
  Delete "$INSTDIR\vk_swiftshader.dll"
  Delete "$INSTDIR\vk_swiftshader_icd.json"
  Delete "$INSTDIR\vulkan-1.dll"
  Delete "$INSTDIR\Uninstall HappVPN.exe"
  RMDir /r "$INSTDIR\resources"
  RMDir /r "$INSTDIR\locales"
  RMDir "$INSTDIR"
!macroend
