; Cash Drawer's Setup. Built only by build-installer.ps1, which passes the four defines.
; The settings and the log live in %ProgramData%\CashDrawer, one folder for the whole computer that every user may
; write: neither an upgrade nor an uninstall touches them.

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
; The program runs as the Windows user at the till, not as the administrator who installed it.
Name: "{commonappdata}\CashDrawer"; Permissions: users-modify; Flags: uninsneveruninstall

[Files]
Source: "{#ImageDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Icons]
Name: "{group}\{cm:ProgramName}"; Filename: "{app}\CashDrawer.exe"
Name: "{commonstartup}\{cm:ProgramName}"; Filename: "{app}\CashDrawer.exe"; Tasks: autostart

[Run]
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
