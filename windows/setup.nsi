Unicode true
!include MUI2.nsh
!include FileFunc.nsh
Name "ZORIVA AI"
OutFile "ZORIVA-AI-Setup-0.3.1.exe"
InstallDir "$LOCALAPPDATA\Programs\ZORIVA AI"
RequestExecutionLevel user
SetCompressor /SOLID lzma
!define MUI_ICON icon.ico
!define MUI_UNICON icon.ico
!define UN "Software\Microsoft\Windows\CurrentVersion\Uninstall\ZORIVA AI"
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\ZORIVA AI.exe"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE English
VIProductVersion 0.3.1.0
VIAddVersionKey ProductName "ZORIVA AI"
VIAddVersionKey FileDescription "ZORIVA AI setup"
VIAddVersionKey FileVersion "0.3.1"
VIAddVersionKey LegalCopyright "ZORIVA AI"
Section
  nsExec::Exec 'taskkill /IM "ZORIVA AI.exe" /F'
  Sleep 800
  SetOutPath "$INSTDIR"
  File /r "dist/win-unpacked/*.*"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\ZORIVA AI.lnk" "$INSTDIR\ZORIVA AI.exe"
  CreateShortcut "$DESKTOP\ZORIVA AI.lnk" "$INSTDIR\ZORIVA AI.exe"
  WriteRegStr HKCU "${UN}" DisplayName "ZORIVA AI"
  WriteRegStr HKCU "${UN}" DisplayIcon "$INSTDIR\ZORIVA AI.exe"
  WriteRegStr HKCU "${UN}" DisplayVersion "0.3.1"
  WriteRegStr HKCU "${UN}" Publisher "ZORIVA AI"
  WriteRegStr HKCU "${UN}" UninstallString '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${UN}" NoModify 1
SectionEnd
Section Uninstall
  nsExec::Exec 'taskkill /IM "ZORIVA AI.exe" /F'
  Sleep 800
  DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "com.zorivaai.desktop"
  Delete "$SMPROGRAMS\ZORIVA AI.lnk"
  Delete "$DESKTOP\ZORIVA AI.lnk"
  DeleteRegKey HKCU "${UN}"
  RMDir /r "$INSTDIR"
SectionEnd
