<#
Builds CashDrawer-Setup-x.y.z.exe: the jar, a Windows program with a Java runtime of its own (jpackage), and the
Setup around it (Inno Setup 6). The customer's computer needs no Java.

  packaging\build-installer.ps1                  the Setup
  packaging\build-installer.ps1 -Jdk C:\path     the JDK whose runtime is packed (default: JAVA_HOME)
  packaging\build-installer.ps1 -SkipTests       do not run the tests first
  packaging\build-installer.ps1 -AnyJdk          pack a JDK other than the one below - for a trial, never a release

The runtime every customer gets is the JDK named here, so a Setup is the same whichever computer builds it. To move to
a newer one, change these two lines in a commit of its own, and say so in the release notes.
#>
param(
    [switch]$SkipTests,
    [switch]$AnyJdk,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$InnoCompiler = ''
)

$expectedImplementor = 'Eclipse Adoptium'
$expectedVersion = '25.0.5'

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $PSScriptRoot 'out'
$buildDir = 'target-installer'
# What the program needs of the JDK, as jdeps --print-module-deps reads the jar (jdk.jfr is JavaFX's). jdk.charsets and
# jdk.localedata are for an Arabic Windows: its own code page and locale are not in java.base.
$modules = 'java.base,java.desktop,java.logging,jdk.httpserver,jdk.jfr,jdk.unsupported,jdk.charsets,jdk.localedata'

function Invoke-Step([string]$What, [scriptblock]$Run) {
    Write-Host "== $What"
    & $Run
    if ($LASTEXITCODE -ne 0) { throw "$What failed with exit code $LASTEXITCODE." }
}

# ---- the tools ----
if (-not $Jdk -or -not (Test-Path (Join-Path $Jdk 'bin\jpackage.exe'))) {
    throw "No JDK with jpackage at '$Jdk'. Set JAVA_HOME to $expectedImplementor $expectedVersion, or pass -Jdk."
}
# Read from the JDK's release file: "java -version" writes to stderr, which stops a Windows PowerShell 5.1 script.
$release = @{}
Get-Content (Join-Path $Jdk 'release') | Where-Object { $_ -match '^(\w+)="?(.*?)"?$' } |
    ForEach-Object { $release[$Matches[1]] = $Matches[2] }
$implementor = $release['IMPLEMENTOR']
$jdkVersion = $release['JAVA_VERSION']
if ($implementor -ne $expectedImplementor -or $jdkVersion -ne $expectedVersion) {
    $found = "$implementor $jdkVersion at $Jdk"
    if (-not $AnyJdk) {
        throw "The Setup packs $expectedImplementor $expectedVersion, and this JDK is $found. Install that one and pass -Jdk, or change the version this script names."
    }
    Write-Warning "Packing $found instead of $expectedImplementor $expectedVersion (-AnyJdk). Do not release this Setup."
}
$java = Join-Path $Jdk 'bin\java.exe'
$jpackage = Join-Path $Jdk 'bin\jpackage.exe'
if (-not $InnoCompiler) {
    $InnoCompiler = @("${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe", "$env:ProgramFiles\Inno Setup 6\ISCC.exe") |
        Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $InnoCompiler -or -not (Test-Path $InnoCompiler)) {
    throw 'Inno Setup 6 was not found. Install it from https://jrsoftware.org/isdl.php or pass -InnoCompiler.'
}

# ---- the version ----
[xml]$pom = Get-Content (Join-Path $root 'pom.xml') -Encoding UTF8
$version = ($pom.project.version -replace '-SNAPSHOT', '')
Write-Host "Cash Drawer $version, runtime $implementor $jdkVersion from $Jdk"

# ---- the jar ----
$env:JAVA_HOME = $Jdk
$goal = @('-q', '-f', (Join-Path $root 'pom.xml'), 'clean', 'package', "-Ddrawer.build.dir=$buildDir")
if ($SkipTests) { $goal += '-DskipTests' }
Invoke-Step 'Maven build' { & mvn @goal }
$jar = Join-Path $root "app\$buildDir\cash-drawer.jar"
if (-not (Test-Path $jar)) { throw "The build left no jar at $jar." }

# ---- the program ----
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
$stage = Join-Path $out 'input'
New-Item -ItemType Directory -Force $stage | Out-Null
Copy-Item $jar $stage
# JNA's own DLL, beside the jar: loaded from there, it is not unpacked from the jar to a temporary folder at every
# start - 60 ms of each "CashDrawerCli open". Taken from the jar itself, so it is always the JNA the jar was built with.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($jar)
try {
    $dispatch = $zip.Entries | Where-Object { $_.FullName -eq 'com/sun/jna/win32-x86-64/jnidispatch.dll' }
    if (-not $dispatch) { throw "The jar carries no com/sun/jna/win32-x86-64/jnidispatch.dll." }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($dispatch, (Join-Path $stage 'jnidispatch.dll'), $true)
} finally {
    $zip.Dispose()
}
$icon = Join-Path $out 'cash-drawer.ico'
Invoke-Step 'Icon' { & $java -cp $jar com.hamza.cashdrawer.app.AppIcon $icon }

$image = Join-Path $out 'image'
Invoke-Step 'jpackage' {
    & $jpackage --type app-image --name CashDrawer --dest $image --input $stage `
        --main-jar cash-drawer.jar --main-class com.hamza.cashdrawer.app.Main `
        --icon $icon --app-version $version --vendor 'Mohamed Salah' `
        --java-options '--enable-native-access=ALL-UNNAMED' --java-options '-Dfile.encoding=UTF-8' `
        --java-options '-Djna.boot.library.path=$APPDIR' `
        --add-modules $modules `
        --add-launcher "CashDrawerCli=$(Join-Path $PSScriptRoot 'cli-launcher.properties')"
}
$program = Join-Path $image 'CashDrawer'

# The packed program must answer before a Setup is made of it.
Invoke-Step 'Packed program answers' { & (Join-Path $program 'CashDrawerCli.exe') where | Out-Null }

# ---- the Setup ----
Invoke-Step 'Inno Setup' {
    & $InnoCompiler /Q "/DAppVersion=$version" "/DImageDir=$program" "/DOutDir=$out" "/DIconFile=$icon" `
        (Join-Path $PSScriptRoot 'setup.iss')
}
$setup = Join-Path $out "CashDrawer-Setup-$version.exe"
if (-not (Test-Path $setup)) { throw "Inno Setup left no file at $setup." }
$hash = (Get-FileHash $setup -Algorithm SHA256).Hash
Write-Host ''
Write-Host "Setup:   $setup"
Write-Host ("Size:    {0:N1} MB" -f ((Get-Item $setup).Length / 1MB))
Write-Host "SHA-256: $hash"
