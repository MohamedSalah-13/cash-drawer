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

# Whether $Path, or a folder above it up to $Under, is a link. Another user's folders are that user's to arrange, and an
# administrator who followed a link there would copy whatever it leads to into a file every user may read.
function Test-Link([string]$Path, [string]$Under) {
    $at = $Path
    while ($at -and $at.Length -gt $Under.TrimEnd('\').Length) {
        $item = Get-Item -LiteralPath $at -Force -ErrorAction SilentlyContinue
        if ($item -and ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { return $true }
        $at = Split-Path -Parent $at
    }
    return $false
}

# When 0.1.0 was last used from this folder: its log's last line, or its settings' last change.
function Get-LastUse([string]$From) {
    @('openings.csv', 'settings.properties') | ForEach-Object { Join-Path $From $_ } |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } |
        ForEach-Object { (Get-Item -LiteralPath $_ -Force).LastWriteTimeUtc } | Sort-Object | Select-Object -Last 1
}

# The folder whose 0.1.0 files this computer takes: the installing user's, or else the last used of the other users'.
function Find-Adopted {
    if ($AdoptFrom -and (Test-Path -LiteralPath (Join-Path $AdoptFrom 'settings.properties') -PathType Leaf)) {
        return $AdoptFrom
    }
    if (-not $AdoptFromProfiles -or -not (Test-Path -LiteralPath $AdoptFromProfiles)) { return '' }
    $found = foreach ($key in Get-ChildItem -LiteralPath $AdoptFromProfiles) {
        # People's accounts - this computer's, a domain's or Entra ID's - and not the services'.
        if ($key.PSChildName -notmatch '^S-1-(5-21|12-1)-[\d-]+$') { continue }
        $userHome = [string]$key.GetValue('ProfileImagePath')
        if (-not $userHome) { continue }
        $from = Join-Path $userHome 'AppData\Roaming\CashDrawer'
        $links = @('settings.properties', 'openings.csv') | Where-Object { Test-Link (Join-Path $from $_) $userHome }
        if ($links) { continue }
        if (-not (Test-Path -LiteralPath (Join-Path $from 'settings.properties') -PathType Leaf)) { continue }
        [pscustomobject]@{ Folder = $from; LastUse = Get-LastUse $from }
    }
    $last = $found | Sort-Object LastUse | Select-Object -Last 1
    if ($last) { return $last.Folder }
    return ''
}

# A 0.1.0 user's settings and log, where this computer has none of its own yet. The log first: settings that arrived
# without it would make the next install skip it. A copy that fails must not leave the folder open: it is said, and the
# permissions are set all the same.
try {
    if (Test-Empty (Join-Path $Folder 'settings.properties')) {
        $adopted = Find-Adopted
        foreach ($name in @('openings.csv', 'settings.properties')) {
            if (-not $adopted) { break }
            $source = Join-Path $adopted $name
            $target = Join-Path $Folder $name
            if ((Test-Path -LiteralPath $source -PathType Leaf) -and (Test-Empty $target)) {
                Copy-Item -LiteralPath $source -Destination $target -Force
            }
        }
    }
} catch {
    Write-Warning "The 0.1.0 settings were not copied: $_"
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
