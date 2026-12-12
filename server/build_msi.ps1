<#
.SYNOPSIS
    Собирает установщик DashKotlin Server (.msi) из готового EXE.

.DESCRIPTION
    Требуется готовый server\dist\DashKotlinServer.exe (см. build_exe.bat).
    WiX Toolset 3.14 скачивается автоматически при первом запуске в server\tools\wix314.

.EXAMPLE
    .\build_msi.ps1
    .\build_msi.ps1 -Version 2.2.0
#>
[CmdletBinding()]
param(
    [string]$Version = "2.2.0",
    [string]$ExePath,
    [string]$OutputPath,
    [switch]$NoDownload
)

$ErrorActionPreference = "Stop"

$serverDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$wixDir    = Join-Path $serverDir "tools\wix314"
$wxs       = Join-Path $serverDir "installer\DashKotlinServer.wxs"
$buildDir  = Join-Path $serverDir "build\msi"

if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "Версия должна быть в формате X.Y.Z (например 2.2.0), получено: '$Version'"
}

if (-not $ExePath) { $ExePath = Join-Path $serverDir "dist\DashKotlinServer.exe" }
if (-not (Test-Path $ExePath)) {
    throw "Не найден EXE: $ExePath. Сначала соберите его: server\build_exe.bat"
}
$ExePath = (Resolve-Path $ExePath).Path

$IconPath = Join-Path $serverDir "..\icon.ico"
if (-not (Test-Path $IconPath)) { throw "Не найден icon.ico: $IconPath" }
$IconPath = (Resolve-Path $IconPath).Path

if (-not $OutputPath) { $OutputPath = Join-Path $serverDir "dist\DashKotlinServer-$Version-x64.msi" }

$candle = Join-Path $wixDir "candle.exe"
$light  = Join-Path $wixDir "light.exe"

# ── WiX Toolset ──────────────────────────────────────────────────────────────
if (-not (Test-Path $candle)) {
    if ($NoDownload) {
        throw "WiX Toolset не найден в $wixDir (запуск с -NoDownload)."
    }
    Write-Host "[*] WiX Toolset не найден, скачивание wix314-binaries.zip..."
    $toolsDir = Split-Path -Parent $wixDir
    New-Item -ItemType Directory -Force -Path $toolsDir | Out-Null
    $zip = Join-Path $toolsDir "wix314-binaries.zip"
    $url = "https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip"

    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    if (-not (Test-Path $zip)) {
        Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    }
    Expand-Archive -Path $zip -DestinationPath $wixDir -Force
    Write-Host "    WiX распакован в $wixDir"
}

New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
$wixobj = Join-Path $buildDir "DashKotlinServer.wixobj"

# ── Компиляция и линковка ────────────────────────────────────────────────────
Write-Host "[1/2] Компиляция WiX-исходника..."
& $candle -nologo -arch x64 -ext WixFirewallExtension "-dVersion=$Version" "-dExePath=$ExePath" "-dIconPath=$IconPath" -out $wixobj $wxs
if ($LASTEXITCODE -ne 0) { throw "candle.exe завершился с ошибкой ($LASTEXITCODE)." }

Write-Host "[2/2] Сборка MSI..."
& $light -nologo -ext WixFirewallExtension -out $OutputPath $wixobj
if ($LASTEXITCODE -ne 0) { throw "light.exe завершился с ошибкой ($LASTEXITCODE)." }

Write-Host ""
Write-Host "Готово: $OutputPath" -ForegroundColor Green
