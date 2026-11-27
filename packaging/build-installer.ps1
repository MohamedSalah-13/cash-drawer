<#
Builds CashDrawer-Setup-x.y.z.exe: the jar, a Windows program with a Java runtime of its own (jpackage), and the
Setup around it (Inno Setup 6). The customer's computer needs no Java.

  packaging\build-installer.ps1                  the Setup, from a build that carries the licence's public key
  packaging\build-installer.ps1 -AllowOpenBuild  a Setup that asks for no licence - for a trial on your own machines
  packaging\build-installer.ps1 -Jdk C:\path     the JDK whose runtime is packed (default: JAVA_HOME)
  packaging\build-installer.ps1 -SkipTests       do not run the tests first
#>
param(
    [switch]$AllowOpenBuild,
    [switch]$SkipTests,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$InnoCompiler = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $PSScriptRoot 'out'
$buildDir = 'target-installer'
# What the program needs of the JDK. jdk.charsets and jdk.localedata are for an Arabic Windows: its own code page and
# locale are not in java.base.
$modules = 'java.base,java.desktop,java.logging,jdk.httpserver,jdk.unsupported,jdk.charsets,jdk.localedata'

function Invoke-Step([string]$What, [scriptblock]$Run) {
    Write-Host "== $What"
    & $Run
    if ($LASTEXITCODE -ne 0) { throw "$What failed with exit code $LASTEXITCODE." }
}

# ---- the tools ----
if (-not $Jdk -or -not (Test-Path (Join-Path $Jdk 'bin\jpackage.exe'))) {
    throw "No JDK with jpackage at '$Jdk'. Set JAVA_HOME to a JDK 21 or later, or pass -Jdk."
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

# ---- the licence's key ----
$keyFile = Join-Path $root 'app\src\main\resources\com\hamza\cashdrawer\app\license.properties'
$keyLine = Get-Content $keyFile -Encoding UTF8 | Where-Object { $_ -match '^\s*publicKey\s*=' } | Select-Object -First 1
$hasKey = $keyLine -and (($keyLine -replace '^\s*publicKey\s*=', '').Trim().Length -gt 0)
if (-not $hasKey -and -not $AllowOpenBuild) {
    throw "license.properties carries no public key, so this Setup would ask no customer for a licence. Paste the product's public key there, or pass -AllowOpenBuild for a Setup of your own."
}
if (-not $hasKey) { Write-Warning 'OPEN BUILD: this Setup asks for no licence. Do not give it to a customer.' }

# ---- the version ----
[xml]$pom = Get-Content (Join-Path $root 'pom.xml') -Encoding UTF8
$version = ($pom.project.version -replace '-SNAPSHOT', '')
# Read from the JDK's release file: "java -version" writes to stderr, which stops a Windows PowerShell 5.1 script.
$runtime = Get-Content (Join-Path $Jdk 'release') | Where-Object { $_ -match '^(JAVA_VERSION|IMPLEMENTOR)=' }
Write-Host "Cash Drawer $version, runtime packed from $Jdk ($($runtime -join ', '))"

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
$icon = Join-Path $out 'cash-drawer.ico'
Invoke-Step 'Icon' { & $java -cp $jar com.hamza.cashdrawer.app.AppIcon $icon }

$image = Join-Path $out 'image'
Invoke-Step 'jpackage' {
    & $jpackage --type app-image --name CashDrawer --dest $image --input $stage `
        --main-jar cash-drawer.jar --main-class com.hamza.cashdrawer.app.Main `
        --icon $icon --app-version $version --vendor 'Hamza Software' `
        --java-options '--enable-native-access=ALL-UNNAMED' --java-options '-Dfile.encoding=UTF-8' `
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
if (-not $hasKey) { Write-Warning 'OPEN BUILD: asks for no licence.' }
