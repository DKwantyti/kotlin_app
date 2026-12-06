[CmdletBinding(DefaultParameterSetName = 'Start')]
param(
    [Parameter(ParameterSetName = 'Start')]
    [switch]$Android,

    [Parameter(ParameterSetName = 'Start')]
    [string]$Device,

    [Parameter(Mandatory, ParameterSetName = 'Stop')]
    [switch]$Stop
)

$ErrorActionPreference = 'Stop'

function Invoke-Checked {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "'$Program $($Arguments -join ' ')' exited with code $LASTEXITCODE."
    }
}

function Find-Adb {
    $command = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $properties = Join-Path $PSScriptRoot 'local.properties'
    $sdk = if (Test-Path -LiteralPath $properties) {
        $line = Get-Content -LiteralPath $properties | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } |
            Select-Object -First 1
        if ($line) { ($line -split '=', 2)[1].Trim().Replace('\:', ':').Replace('\\', '\') }
    }

    foreach ($directory in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $sdk)) {
        if (!$directory) { continue }
        $candidate = Join-Path $directory 'platform-tools/adb.exe'
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    throw 'adb was not found. Install Android SDK Platform-Tools and set ANDROID_HOME or sdk.dir.'
}

function Find-AndroidJdk {
    $studioPaths = Get-ItemProperty -Path @('HKLM:\SOFTWARE\Android Studio', 'HKCU:\SOFTWARE\Android Studio') `
        -ErrorAction SilentlyContinue | ForEach-Object { $_.Path }
    $studioPaths = @($studioPaths) + @("$env:ProgramFiles\Android\Android Studio")
    $studioJdks = $studioPaths | Where-Object { $_ } | ForEach-Object { Join-Path $_ 'jbr' }
    $pathJava = Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue
    $pathJdk = if ($pathJava) { Split-Path -Parent (Split-Path -Parent $pathJava.Source) }

    foreach ($directory in (@($env:JAVA_HOME, $env:STUDIO_JDK) + @($studioJdks) + @($pathJdk))) {
        if (!$directory) { continue }
        $bin = Join-Path $directory 'bin'
        if ((Test-Path -LiteralPath (Join-Path $bin 'java.exe') -PathType Leaf) -and
            (Test-Path -LiteralPath (Join-Path $bin 'javac.exe') -PathType Leaf) -and
            (Test-Path -LiteralPath (Join-Path $bin 'jlink.exe') -PathType Leaf)) {
            return $directory
        }
    }
    throw 'Android needs a full JDK with java, javac and jlink. Set JAVA_HOME to the Android Studio jbr directory or a compatible JDK.'
}

$originalJavaHome = $env:JAVA_HOME
Push-Location -LiteralPath $PSScriptRoot
try {
    if (!(Get-Command docker -CommandType Application -ErrorAction SilentlyContinue)) {
        throw 'Docker was not found. Start Docker with the Compose plugin available on PATH.'
    }
    $compose = @('compose', '--profile', 'api')
    if ($Stop) {
        Invoke-Checked docker ($compose + 'down')
        return
    }

    if ($Device -and !$Android) { throw 'Use -Device with -Android.' }
    if ($Android) {
        $adb = Find-Adb
        $env:JAVA_HOME = Find-AndroidJdk
        Write-Host "Android JDK: $env:JAVA_HOME"
        $devices = @(Invoke-Checked $adb @('devices') | ForEach-Object {
            if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] }
        })
        if ($Device) {
            if ($Device -notin $devices) { throw "Android device '$Device' is not ready. Check adb devices." }
        } elseif ($devices.Count -eq 1) {
            $Device = $devices[0]
        } else {
            throw 'Start one emulator or authorize a USB device. If several are ready, use -Device <serial>.'
        }
    }

    Invoke-Checked docker ($compose + @('up', '--detach', '--build', '--wait', '--wait-timeout', '90'))
    $published = Invoke-Checked docker ($compose + @('port', 'api', '8080')) | Select-Object -First 1
    $port = ($published -split ':')[-1]
    $health = Invoke-RestMethod -Uri "http://localhost:$port/health" -TimeoutSec 10
    if ($health.status -ne 'ok') { throw 'The API did not return status ok.' }
    Write-Host "API ready at http://localhost:$port"

    if ($Android) {
        Invoke-Checked '.\gradlew.bat' @(':app:assembleDebug')
        Invoke-Checked $adb @('-s', $Device, 'install', '-r', 'app/build/outputs/apk/debug/app-debug.apk')
        Invoke-Checked $adb @('-s', $Device, 'shell', 'am', 'start', '-n', 'com.university.messenger/.ui.login.LoginActivity')
        if ($port -ne '8080' -or $Device -notlike 'emulator-*') {
            Write-Host "Set the device-accessible API URL with port $port in Server settings."
        }
    }
} finally {
    $env:JAVA_HOME = $originalJavaHome
    Pop-Location
}
