<#
.SYNOPSIS
    Publishes the version in pom.xml as a GitHub release that installed copies will be offered.

.DESCRIPTION
    The work is done by desktop-updater's tools\publish-release.ps1, which is expected in a clone of
    https://github.com/MohamedSalah-13/desktop-updater beside this project (or where the
    DESKTOP_UPDATER_HOME environment variable points). It checks the project, runs build-installer.ps1, publishes
    the Setup under the name the program looks for, and reads the release back the way an installed copy does.

    The release's description is what customers see as "What's new": write it in docs\release-notes\v<version>.md.

.EXAMPLE
    .\packaging\release.ps1 -DryRun       # builds, names the installer, publishes nothing
    .\packaging\release.ps1               # the tag v<version> must exist and be at HEAD
    .\packaging\release.ps1 -CreateTag    # tags HEAD first
    .\packaging\release.ps1 -Required     # every older copy must install it; no "Skip this version"
    .\packaging\release.ps1 -VerifyOnly   # which release is an installed copy offered right now?
#>
param(
    [switch]$DryRun,
    [switch]$SkipBuild,
    [switch]$CreateTag,
    [switch]$VerifyOnly,
    [switch]$Required,
    [switch]$PreRelease
)

$project = Split-Path -Parent $PSScriptRoot

# --- this project ---------------------------------------------------------------------------------
# AssetGlob is the text TrayApp gives .asset("..."): the two must stay the same.
$release = @{
    Title        = 'Cash Drawer {version}'
    AssetName    = 'CashDrawer-Setup-{version}.exe'
    AssetGlob    = 'CashDrawer-Setup-*.exe'
    BuildScript  = 'packaging\build-installer.ps1'
    InstallerDir = 'packaging\out'
}
$notes = Join-Path $project 'docs\release-notes'
# --------------------------------------------------------------------------------------------------

$version = ([xml](Get-Content (Join-Path $project 'pom.xml') -Encoding UTF8)).project.version -replace '-SNAPSHOT', ''
$notesFile = Join-Path $notes "v$version.md"
if (Test-Path -LiteralPath $notesFile) { $release.NotesFile = $notesFile }

# desktop-updater is looked for beside the repository, wherever in it this script sits.
$updaterHome = $env:DESKTOP_UPDATER_HOME
if (-not $updaterHome) {
    $repository = & git -C $project rev-parse --show-toplevel 2>$null
    if (-not $repository) { $repository = $project }
    $updaterHome = Join-Path (Split-Path -Parent $repository) 'desktop-updater'
}
$shared = Join-Path $updaterHome 'tools\publish-release.ps1'
if (-not (Test-Path -LiteralPath $shared)) {
    throw "desktop-updater was not found at $updaterHome. Clone https://github.com/MohamedSalah-13/desktop-updater beside this project, or set DESKTOP_UPDATER_HOME."
}

& $shared -ProjectDir $project @release @PSBoundParameters
