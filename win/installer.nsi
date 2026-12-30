; MyAlbum Windows installer (NSIS) — built with makensis directly because
; electron-builder's NSIS target requires wine on Linux for resource editing.
; Defines: VERSION, OUTFILE, PAYLOAD (win-unpacked dir), ICON
Unicode True
!include "MUI2.nsh"

Name "My Album"
OutFile "${OUTFILE}"
InstallDir "$LOCALAPPDATA\Programs\My Album"
InstallDirRegKey HKCU "Software\MyAlbum" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "My Album"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "CompanyName" "MyAlbum"

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\My Album.exe"
!define MUI_FINISHPAGE_RUN_TEXT "My Album 실행"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Korean"
!insertmacro MUI_LANGUAGE "English"

Section "My Album" SecMain
  SetOutPath "$INSTDIR"
  File /r "${PAYLOAD}\*.*"
  CreateShortcut "$DESKTOP\My Album.lnk" "$INSTDIR\My Album.exe"
  CreateDirectory "$SMPROGRAMS\My Album"
  CreateShortcut "$SMPROGRAMS\My Album\My Album.lnk" "$INSTDIR\My Album.exe"
  CreateShortcut "$SMPROGRAMS\My Album\Uninstall.lnk" "$INSTDIR\Uninstall.exe"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\MyAlbum" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "DisplayName" "My Album"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "Publisher" "MyAlbum"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "DisplayIcon" "$INSTDIR\My Album.exe"
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "NoModify" 1
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum" "NoRepair" 1
SectionEnd

Section "Uninstall"
  Delete "$DESKTOP\My Album.lnk"
  RMDir /r "$SMPROGRAMS\My Album"
  RMDir /r "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\MyAlbum"
  DeleteRegKey HKCU "Software\MyAlbum"
SectionEnd
