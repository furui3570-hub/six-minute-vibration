$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$BuildDir = Join-Path $ProjectRoot "build"
$DistDir = Join-Path $ProjectRoot "dist"
$PackageName = "com.codex.sixminutevibration"

function Invoke-Checked {
    param(
        [string] $File,
        [string[]] $Arguments
    )

    & $File @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$File failed with exit code $LASTEXITCODE"
    }
}

$Sdk = $env:ANDROID_HOME
if (-not $Sdk) { $Sdk = $env:ANDROID_SDK_ROOT }
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not (Test-Path $Sdk)) { throw "Android SDK not found." }

$BuildToolsDir = Get-ChildItem (Join-Path $Sdk "build-tools") -Directory |
    Sort-Object { [version]$_.Name } -Descending |
    Select-Object -First 1
if (-not $BuildToolsDir) { throw "Android build-tools not found." }

$PlatformDir = Get-ChildItem (Join-Path $Sdk "platforms") -Directory |
    Where-Object { Test-Path (Join-Path $_.FullName "android.jar") } |
    Sort-Object { [double]($_.Name -replace "^android-", "") } -Descending |
    Select-Object -First 1
if (-not $PlatformDir) { throw "Android platform android.jar not found." }

$AndroidJar = Join-Path $PlatformDir.FullName "android.jar"
$Aapt2 = Join-Path $BuildToolsDir.FullName "aapt2.exe"
$D8 = Join-Path $BuildToolsDir.FullName "d8.bat"
$Zipalign = Join-Path $BuildToolsDir.FullName "zipalign.exe"
$ApkSigner = Join-Path $BuildToolsDir.FullName "apksigner.bat"

$JdkCandidates = @()
if ($env:JAVA_HOME) { $JdkCandidates += $env:JAVA_HOME }
$JdkCandidates += "C:\Program Files\Java\latest"
$JdkCandidates += Get-ChildItem "C:\Program Files\Java" -Directory -ErrorAction SilentlyContinue |
    Select-Object -ExpandProperty FullName
$JdkCandidates += Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
    Select-Object -ExpandProperty FullName
if (Get-Command javac -ErrorAction SilentlyContinue) {
    $JdkCandidates += Split-Path -Parent (Split-Path -Parent (Get-Command javac).Source)
}

$JavaHome = $JdkCandidates |
    Where-Object {
        (Test-Path (Join-Path $_ "bin\javac.exe")) -and
        (Test-Path (Join-Path $_ "bin\jar.exe")) -and
        (Test-Path (Join-Path $_ "bin\keytool.exe"))
    } |
    Select-Object -First 1

if (-not $JavaHome) { throw "JDK not found." }
$env:JAVA_HOME = $JavaHome
$Javac = Join-Path $JavaHome "bin\javac.exe"
$Jar = Join-Path $JavaHome "bin\jar.exe"
$Keytool = Join-Path $JavaHome "bin\keytool.exe"

Remove-Item -Recurse -Force $BuildDir -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force $DistDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $BuildDir, $DistDir | Out-Null

$CompiledRes = Join-Path $BuildDir "compiled.zip"
$GeneratedDir = Join-Path $BuildDir "generated"
$ClassesDir = Join-Path $BuildDir "classes"
$DexDir = Join-Path $BuildDir "dex"
$ClassesJar = Join-Path $BuildDir "classes.jar"
$BaseApk = Join-Path $BuildDir "base.apk"
$UnsignedApk = Join-Path $BuildDir "unsigned.apk"
$AlignedApk = Join-Path $BuildDir "aligned.apk"
$Keystore = Join-Path $ProjectRoot "debug.keystore"
$OutApk = Join-Path $DistDir "TenMinuteRingtone.apk"

New-Item -ItemType Directory -Force $GeneratedDir, $ClassesDir, $DexDir | Out-Null

Invoke-Checked $Aapt2 @(
    "compile",
    "--dir", (Join-Path $ProjectRoot "res"),
    "-o", $CompiledRes
)

Invoke-Checked $Aapt2 @(
    "link",
    "-o", $BaseApk,
    "-I", $AndroidJar,
    "--manifest", (Join-Path $ProjectRoot "AndroidManifest.xml"),
    "--java", $GeneratedDir,
    "-R", $CompiledRes,
    "--min-sdk-version", "23",
    "--target-sdk-version", "33",
    "--version-code", "3",
    "--version-name", "3.0",
    "--rename-manifest-package", $PackageName,
    "--auto-add-overlay"
)

$JavaSources = @()
$JavaSources += Get-ChildItem (Join-Path $ProjectRoot "src") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$JavaSources += Get-ChildItem $GeneratedDir -Recurse -Filter *.java | ForEach-Object { $_.FullName }

$JavacArgs = @(
    "-encoding", "UTF-8",
    "-source", "1.8",
    "-target", "1.8",
    "-bootclasspath", $AndroidJar,
    "-d", $ClassesDir
) + $JavaSources
Invoke-Checked $Javac $JavacArgs

Invoke-Checked $Jar @("cf", $ClassesJar, "-C", $ClassesDir, ".")
Invoke-Checked $D8 @("--release", "--min-api", "23", "--lib", $AndroidJar, "--output", $DexDir, $ClassesJar)
if (-not (Test-Path (Join-Path $DexDir "classes.dex"))) {
    throw "classes.dex was not created."
}

Copy-Item $BaseApk $UnsignedApk
Invoke-Checked $Jar @("uf", $UnsignedApk, "-C", $DexDir, "classes.dex")

if (-not (Test-Path $Keystore)) {
    Invoke-Checked $Keytool @(
        "-genkeypair",
        "-keystore", $Keystore,
        "-storepass", "android",
        "-keypass", "android",
        "-alias", "androiddebugkey",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=Codex Debug,O=Codex,C=US"
    )
}

Invoke-Checked $Zipalign @("-f", "4", $UnsignedApk, $AlignedApk)
Invoke-Checked $ApkSigner @(
    "sign",
    "--ks", $Keystore,
    "--ks-pass", "pass:android",
    "--key-pass", "pass:android",
    "--out", $OutApk,
    $AlignedApk
)

Invoke-Checked $ApkSigner @("verify", "--verbose", $OutApk)
Write-Host "Built: $OutApk"
