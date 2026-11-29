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

  packaging\protect-data.ps1 -Folder C:\ProgramData\CashDrawer
#>
param(
    [Parameter(Mandatory = $true)] [string]$Folder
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
