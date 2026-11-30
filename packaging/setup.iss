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
ar.NotProtected=تم تثبيت البرنامج، لكن لم تكتمل حماية مجلد بياناته، وقد يستطيع الكاشير تغيير الإعدادات والسجل:%n%n%1%n%nأغلق كل برنامج يفتح ملفًا من هذا المجلد، أو أعد تشغيل الجهاز، ثم شغّل ملف التثبيت مرة أخرى.
en.NotProtected=The program is installed, but protecting its data folder failed, and a cashier may be able to change the settings and the log:%n%n%1%n%nClose every program that has a file of this folder open, or restart the computer, then run Setup again.
ar.NotCarriedOver=تم تثبيت البرنامج وحماية مجلد بياناته، لكن تعذّر نقل إعدادات سابقة أو سجل فتح سابق إليه:%n%n%1%n%nراجع الإعدادات، ومنها الرقم السري، وسجل الفتح قبل استعمال البرنامج. لم يحذف ملف التثبيت شيئًا منها: ما كان في هذا المجلد تجده باسم فيه ‎.old-‎ بجانبه أو داخله، وملفات الإصدار 0.1.0 في مكانها.
en.NotCarriedOver=The program is installed and its data folder is protected, but earlier settings or an earlier opening log could not be carried over to it:%n%n%1%n%nCheck the settings, the secret number among them, and the opening log before the program is used. Setup deleted none of them: what was in this folder is under a name with .old- beside it or in it, and version 0.1.0's files are where they were.

[Tasks]
Name: "autostart"; Description: "{cm:AutoStart}"

[InstallDelete]
; Replaced whole: an upgrade must not leave the older jar or runtime beside the new.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#ImageDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "protect-data.ps1"; DestDir: "{app}"; Flags: ignoreversion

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

// The program's own updates run Setup with /SILENT /SUPPRESSMSGBOXES, with a person at the computer, and those switches
// hide a SuppressibleMsgBox: a cashier would work on with no secret number, and nobody told. MsgBox is always shown. Only
// with /VERYSILENT, which a tool uses where nobody is there to press OK, may the switches hide it. Either way it is in
// Setup's log, when there is one.
function VerySilent: Boolean;
var
  I: Integer;
begin
  Result := False;
  for I := 1 to ParamCount do
    if CompareText(ParamStr(I), '/VERYSILENT') = 0 then
      Result := True;
end;

procedure Tell(const Text: String);
begin
  Log(Text);
  if VerySilent then
    SuppressibleMsgBox(Text, mbError, MB_OK, IDOK)
  else
    MsgBox(Text, mbError, MB_OK);
end;

// On every install and upgrade, as the administrator installing: the data folder, its files and who may write them.
// The folder has no entry in Dirs: made there, it would have the permissions of ProgramData until this runs, and those
// let every user put files into it or make it a link. The userappdata is the administrator's, who need not be the
// cashier: the list of the computer's users goes with it.
procedure CurStepChanged(CurStep: TSetupStep);
var
  Data, Parameters: String;
  Code: Integer;
begin
  if CurStep <> ssPostInstall then
    exit;
  Data := ExpandConstant('{commonappdata}\CashDrawer');
  Parameters := '-NoProfile -ExecutionPolicy Bypass -File "' + ExpandConstant('{app}\protect-data.ps1') + '"' +
    ' -Folder "' + Data + '"' +
    ' -AdoptFrom "' + ExpandConstant('{userappdata}\CashDrawer') + '"' +
    ' -AdoptFromProfiles "HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList"';
  // Where it could not be started at all, Code is Windows' error and not the script's answer.
  if not Exec(ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'), Parameters, '', SW_HIDE,
      ewWaitUntilTerminated, Code) then
    Tell(FmtMessage(CustomMessage('NotProtected'), [Data]))
  else if Code = 2 then
    Tell(FmtMessage(CustomMessage('NotCarriedOver'), [Data]))
  else if Code <> 0 then
    Tell(FmtMessage(CustomMessage('NotProtected'), [Data]));
end;
