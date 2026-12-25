param(
    [string] $InstancePath = 'C:\curseforge\minecraft\Instances\curse cuycle',
    [string] $OverwolfPath = 'F:\Programs\overwolf\OverwolfLauncher.exe'
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$modsPath = Join-Path $InstancePath 'mods'
$jarName = 'curse-cycle-1.0.6.jar'
$buildJar = Join-Path $projectRoot "build\libs\$jarName"
$instanceJar = Join-Path $modsPath $jarName
$curseForgeAppId = 'cchhcaiapeikjbdbpfplgmpobbcdkdaphclbmkbj'

try {
    if (-not (Test-Path -LiteralPath (Join-Path $InstancePath 'minecraftinstance.json'))) {
        throw "Не найдена CurseForge-инстанция: $InstancePath"
    }
    if (-not (Test-Path -LiteralPath $OverwolfPath)) {
        throw "Не найден Overwolf Launcher: $OverwolfPath"
    }

    $runningMinecraft = Get-CimInstance Win32_Process -Filter "Name = 'javaw.exe' OR Name = 'java.exe'" |
        Where-Object { $_.CommandLine -match 'net\.minecraft\.client\.main\.Main|KnotClient' }
    if ($runningMinecraft) {
        throw 'Сначала закрой Minecraft, чтобы обновить JAR в mods.'
    }

    Push-Location $projectRoot
    try {
        & (Join-Path $projectRoot 'gradlew.bat') build --offline --no-daemon --max-workers=1
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle завершился с кодом $LASTEXITCODE. JAR в CurseForge не изменён."
        }
    }
    finally {
        Pop-Location
    }

    if (-not (Test-Path -LiteralPath $buildJar)) {
        throw "Сборка завершилась без JAR: $buildJar"
    }

    New-Item -ItemType Directory -Path $modsPath -Force | Out-Null
    Copy-Item -LiteralPath $buildJar -Destination $instanceJar -Force
    Write-Host "Обновлён мод: $instanceJar" -ForegroundColor Green

    Start-Process -FilePath $OverwolfPath -ArgumentList @('-launchapp', $curseForgeAppId)
    Write-Host 'CurseForge открыт. Запусти инстанцию «curse cuycle», затем выбери нужный мир.' -ForegroundColor Cyan
}
catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    Read-Host 'Нажми Enter, чтобы закрыть окно'
    exit 1
}

Read-Host 'Готово. Нажми Enter, чтобы закрыть окно'
