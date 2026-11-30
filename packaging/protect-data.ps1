<#
Makes Cash Drawer's data folder the cashier cannot rewrite. The installer runs it, as an administrator, on every install
and upgrade; a test runs it on a folder of its own.

  Administrators, SYSTEM   everything
  Users                    read the folder and the settings
                           add lines to the log, but not change, empty or delete it
                           change the three small working files: the lines waiting for the log, and two locks

The settings - the secret number among them - are then changed only by an administrator: the program asks Windows for
one when "Save" is pressed. This protects only against a cashier who uses a standard Windows account; an administrator
account can change anything.

Every file the program writes is made here, because Users may not create files in the folder.

Version 0.1.0 kept the settings and the log in each user's %APPDATA%\CashDrawer. Its files are copied in when the folder
here has none yet, before the permissions close it - the program itself, run by the cashier, could not write them here
any more. -AdoptFrom names the installing user's folder. Where that has none, -AdoptFromProfiles names the registry key
that lists the computer's users, and the one who used 0.1.0 last is taken: a cashier with a standard account installs
with an administrator's password, and the installing user is then that administrator, who may never have used it.

  packaging\protect-data.ps1 -Folder C:\ProgramData\CashDrawer
  packaging\protect-data.ps1 -Folder C:\ProgramData\CashDrawer -AdoptFrom C:\Users\Owner\AppData\Roaming\CashDrawer `
      -AdoptFromProfiles 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList'
#>
param(
    [Parameter(Mandatory = $true)] [string]$Folder,
    [string]$AdoptFrom = '',
    [string]$AdoptFromProfiles = ''
)

$ErrorActionPreference = 'Stop'

# By SID, not by name: on an Arabic Windows the groups have Arabic names.
$system = '*S-1-5-18'
$admins = '*S-1-5-32-544'
$users = '*S-1-5-32-545'

# Read, and append: read data, attributes and extended attributes, synchronize, read the permissions; add data, and
# write attributes and extended attributes, which appending also asks for. Not write data, not delete.
$appendOnly = '(RD,REA,RA,RC,S,AD,WA,WEA)'

function Invoke-Icacls([string[]]$Arguments) {
    $output = & icacls @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "icacls $($Arguments -join ' ') failed: $output" }
}

New-Item -ItemType Directory -Force -Path $Folder | Out-Null
$files = @{
    'settings.properties'  = 'inherit'
    'openings.csv'         = 'append'
    'openings.pending.csv' = 'modify'
    'openings.lock'        = 'modify'
    'tray.lock'            = 'modify'
}

function Test-Empty([string]$Path) {
    -not (Test-Path -LiteralPath $Path) -or (Get-Item -LiteralPath $Path).Length -eq 0
}

# Opens a file in a folder another user may rearrange at any moment, for an administrator to copy into a file every user
# may read. A check of the path would say nothing about the next time the path is used, so the file is opened once and
# the open file is asked what it is: a plain file, under no second name (a hard link could be a name of someone else's
# file), and really where the path says - a link in any folder on the way leads elsewhere. What is copied is then read
# from that same open file. Identification: a path led to a pipe does not lend the pipe's owner the administrator.
$plainFile = @'
using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

public static class PlainFile {
    [StructLayout(LayoutKind.Sequential)]
    struct Info {
        public uint Attributes;
        public System.Runtime.InteropServices.ComTypes.FILETIME Created, Accessed, Written;
        public uint Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern SafeFileHandle CreateFileW(string name, uint access, uint share, IntPtr security, uint how, uint flags, IntPtr template);
    [DllImport("kernel32.dll")]
    static extern uint GetFileType(SafeFileHandle file);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool GetFileInformationByHandle(SafeFileHandle file, out Info info);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern uint GetFinalPathNameByHandleW(SafeFileHandle file, StringBuilder path, uint size, uint flags);

    const uint Read = 0x80000000, ReadAttributes = 0x80, OpenExisting = 3;
    const uint ShareReadWrite = 3, ShareAll = 7; // without 4, nobody deletes or renames it while it is open
    const uint BackupSemantics = 0x02000000, OpenReparsePoint = 0x00200000, Identification = 0x00110000;
    const uint IsDirectory = 0x10, IsReparsePoint = 0x400, Disk = 1;

    static string FinalPath(SafeFileHandle file) {
        StringBuilder path = new StringBuilder(32768);
        uint length = GetFinalPathNameByHandleW(file, path, (uint) path.Capacity, 0);
        if (length == 0 || length >= path.Capacity) throw new Win32Exception();
        return path.ToString();
    }

    // The file at root\below, to read; null when there is none. The root itself may be a link, nothing below it.
    public static FileStream Open(string root, string below) {
        string expected;
        using (SafeFileHandle folder = CreateFileW(root, ReadAttributes, ShareAll, IntPtr.Zero, OpenExisting,
                BackupSemantics | Identification, IntPtr.Zero)) {
            if (folder.IsInvalid) return NoneOrThrow(Marshal.GetLastWin32Error());
            expected = FinalPath(folder).TrimEnd('\\') + "\\" + below;
        }
        SafeFileHandle file = CreateFileW(Path.Combine(root, below), Read, ShareReadWrite, IntPtr.Zero, OpenExisting,
            OpenReparsePoint | Identification, IntPtr.Zero);
        if (file.IsInvalid) return NoneOrThrow(Marshal.GetLastWin32Error());
        try {
            Info info;
            if (GetFileType(file) != Disk) throw new IOException("not a file: " + expected);
            if (!GetFileInformationByHandle(file, out info)) throw new Win32Exception();
            if ((info.Attributes & (IsDirectory | IsReparsePoint)) != 0 || info.Links != 1
                    || !string.Equals(FinalPath(file), expected, StringComparison.OrdinalIgnoreCase))
                throw new IOException("a link, not followed: " + expected);
            return new FileStream(file, FileAccess.Read);
        } catch {
            file.Dispose();
            throw;
        }
    }

    public static DateTime LastWrite(FileStream file) {
        Info info;
        if (!GetFileInformationByHandle(file.SafeFileHandle, out info)) throw new Win32Exception();
        return DateTime.FromFileTimeUtc(((long) info.Written.dwHighDateTime << 32) | (uint) info.Written.dwLowDateTime);
    }

    static FileStream NoneOrThrow(int error) {
        if (error == 2 || error == 3) return null; // no such file, no such folder
        throw new Win32Exception(error);
    }
}
'@

# One user's 0.1.0 files, open, and when they were last used: the log's last line, or the settings' last change. Nothing
# when the user has no settings. $Below is the way from $Root to the files, empty or ending in a backslash.
function Open-Adopted([string]$Root, [string]$Below) {
    $settings = $null
    $log = $null
    try {
        $settings = [PlainFile]::Open($Root, $Below + 'settings.properties')
        if (-not $settings) { return }
        $log = [PlainFile]::Open($Root, $Below + 'openings.csv')
        $lastUse = [PlainFile]::LastWrite($settings)
        if ($log) { $lastUse = @($lastUse, [PlainFile]::LastWrite($log)) | Sort-Object | Select-Object -Last 1 }
        [pscustomobject]@{ Settings = $settings; Log = $log; LastUse = $lastUse }
    } catch {
        if ($settings) { $settings.Dispose() }
        if ($log) { $log.Dispose() }
        throw
    }
}

# The 0.1.0 files this computer may take: the installing user's alone, or else every other user's who has some.
function Find-Adopted {
    if ($AdoptFrom) {
        $own = Open-Adopted $AdoptFrom ''
        if ($own) { return $own }
    }
    if (-not $AdoptFromProfiles -or -not (Test-Path -LiteralPath $AdoptFromProfiles)) { return }
    foreach ($key in Get-ChildItem -LiteralPath $AdoptFromProfiles) {
        # People's accounts - this computer's, a domain's or Entra ID's - and not the services'.
        if ($key.PSChildName -notmatch '^S-1-(5-21|12-1)-[\d-]+$') { continue }
        $userHome = [string]$key.GetValue('ProfileImagePath')
        if (-not $userHome) { continue }
        try {
            Open-Adopted $userHome 'AppData\Roaming\CashDrawer\'
        } catch {
            Write-Warning "The 0.1.0 settings in $userHome were passed over: $_"
        }
    }
}

function Copy-Adopted([IO.FileStream]$Source, [string]$Target) {
    if (-not $Source -or -not (Test-Empty $Target)) { return }
    $written = [IO.File]::Open($Target, [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try { $Source.CopyTo($written) } finally { $written.Dispose() }
}

# A 0.1.0 user's settings and log, where this computer has none of its own yet. The log first: settings that arrived
# without it would make the next install skip it. A copy that fails must not leave the folder open: it is said, and the
# permissions are set all the same.
$candidates = @()
try {
    if (($AdoptFrom -or $AdoptFromProfiles) -and (Test-Empty (Join-Path $Folder 'settings.properties'))) {
        Add-Type -TypeDefinition $plainFile
        $candidates = @(Find-Adopted)
        $adopted = $candidates | Sort-Object LastUse | Select-Object -Last 1
        if ($adopted) {
            Copy-Adopted $adopted.Log (Join-Path $Folder 'openings.csv')
            Copy-Adopted $adopted.Settings (Join-Path $Folder 'settings.properties')
        }
    }
} catch {
    Write-Warning "The 0.1.0 settings were not copied: $_"
} finally {
    foreach ($candidate in $candidates) {
        $candidate.Settings.Dispose()
        if ($candidate.Log) { $candidate.Log.Dispose() }
    }
}

foreach ($name in $files.Keys) {
    $path = Join-Path $Folder $name
    if (-not (Test-Path -LiteralPath $path)) { New-Item -ItemType File -Path $path | Out-Null }
}

Invoke-Icacls @($Folder, '/inheritance:r', '/grant:r', "${system}:(OI)(CI)F", "${admins}:(OI)(CI)F", "${users}:(OI)(CI)RX")
foreach ($name in $files.Keys) {
    $path = Join-Path $Folder $name
    switch ($files[$name]) {
        'inherit' { Invoke-Icacls @($path, '/reset') }
        'append' { Invoke-Icacls @($path, '/inheritance:r', '/grant:r', "${system}:F", "${admins}:F", "${users}:$appendOnly") }
        'modify' { Invoke-Icacls @($path, '/inheritance:r', '/grant:r', "${system}:F", "${admins}:F", "${users}:M") }
    }
}
