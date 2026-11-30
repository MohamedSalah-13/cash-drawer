; Cash Drawer's Setup. Built only by build-installer.ps1, which passes the four defines.
; The settings and the log live in %ProgramData%\CashDrawer, one folder for the whole computer: neither an upgrade nor
; an uninstall touches them. A cashier may read the settings and add to the log; only an administrator changes them.

#ifndef AppVersion
  #error Run packaging\build-installer.ps1, which passes AppVersion, ImageDir, OutDir and IconFile.
#endif

[Setup]
; Never change the AppId: an upgrade finds the older install by it.
AppId={{8F2C6B1E-5D47-4A39-9C0E-7B1A2D3E4F56}
AppName=Cash Drawer
AppVersion={#AppVersion}
AppPublisher=Mohamed Salah
DefaultDirName={autopf}\CashDrawer
DefaultGroupName=Cash Drawer
DisableProgramGroupPage=yes
DisableDirPage=auto
OutputDir={#OutDir}
OutputBaseFilename=CashDrawer-Setup-{#AppVersion}
SetupIconFile={#IconFile}
UninstallDisplayIcon={app}\CashDrawer.exe
UninstallDisplayName=Cash Drawer
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
CloseApplications=no

[Languages]
Name: "ar"; MessagesFile: "compiler:Languages\Arabic.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
ar.ProgramName=درج الكاشير
en.ProgramName=Cash Drawer
ar.AutoStart=تشغيل البرنامج تلقائيا مع بدء ويندوز
en.AutoStart=Start the program when Windows starts
ar.RunNow=تشغيل درج الكاشير الآن
en.RunNow=Start Cash Drawer now

[Tasks]
Name: "autostart"; Description: "{cm:AutoStart}"

[InstallDelete]
; Replaced whole: an upgrade must not leave the older jar or runtime beside the new.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Dirs]
; Its permissions are protect-data.ps1's, set in [Run]: the cashier reads the settings and adds to the log, no more.
Name: "{commonappdata}\CashDrawer"; Flags: uninsneveruninstall

[Files]
Source: "{#ImageDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "protect-data.ps1"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\{cm:ProgramName}"; Filename: "{app}\CashDrawer.exe"
Name: "{commonstartup}\{cm:ProgramName}"; Filename: "{app}\CashDrawer.exe"; Tasks: autostart

[Run]
; On every install and upgrade, as the administrator installing: the data folder's files and who may write them.
; {userappdata} is that administrator's, who need not be the cashier: the list of the computer's users goes with it.
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\protect-data.ps1"" -Folder ""{commonappdata}\CashDrawer"" -AdoptFrom ""{userappdata}\CashDrawer"" -AdoptFromProfiles ""HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList"""; Flags: runhidden waituntilterminated
Filename: "{app}\CashDrawer.exe"; Description: "{cm:RunNow}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM CashDrawer.exe"; Flags: runhidden; RunOnceId: "StopCashDrawer"

[Code]
// The program sits beside the clock and holds its own files open: it is stopped before they are replaced.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM CashDrawer.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;
