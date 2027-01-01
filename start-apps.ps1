<#
Starts Docker Desktop, Ollama and the job search apps, then opens the dashboard.

  .\start-apps.ps1             Start everything
  .\start-apps.ps1 -Build      Rebuild the apps from the current code first
  .\start-apps.ps1 -NoBrowser  Do not open the dashboard
#>
param([switch]$Build, [switch]$NoBrowser)

$model = 'llama3.2:1b'
$dashboard = 'http://localhost:4200'
Set-Location $PSScriptRoot

function Stop-WithError($message) {
    Write-Host "ERROR: $message" -ForegroundColor Red
    exit 1
}

# cmd hides error output here; Windows PowerShell would report it as a failure.
function Test-Command($command) {
    cmd /c "$command >nul 2>&1"
    return $LASTEXITCODE -eq 0
}

function Wait-Until($name, $seconds, [scriptblock]$check) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while (-not (& $check)) {
        if ((Get-Date) -gt $deadline) { Stop-WithError "$name was not ready after $seconds seconds." }
        Start-Sleep -Seconds 2
    }
    Write-Host "  $name is ready" -ForegroundColor Green
}

function Test-Url($url) {
    try { return (Invoke-WebRequest -UseBasicParsing -TimeoutSec 5 $url).StatusCode -eq 200 }
    catch { return $false }
}

Write-Host '1. Docker'
if (-not (Test-Command 'docker info')) {
    $desktop = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (-not (Test-Path $desktop)) { Stop-WithError "Docker Desktop was not found at $desktop" }
    Write-Host '  Starting Docker Desktop...'
    Start-Process $desktop
}
Wait-Until 'Docker' 180 { Test-Command 'docker info' }

Write-Host '2. Ollama'
if (Test-Command 'docker container inspect ollama') {
    docker start ollama | Out-Null
} else {
    Write-Host '  Creating the Ollama container...'
    docker run -d --name ollama -p 11434:11434 -v ollama:/root/.ollama ollama/ollama:latest | Out-Null
}
if ($LASTEXITCODE -ne 0) { Stop-WithError 'Ollama could not be started.' }
Wait-Until 'Ollama' 60 { Test-Command 'docker exec ollama ollama list' }
if (-not (Test-Command "docker exec ollama ollama show $model")) {
    Write-Host "  Downloading $model (about 1.3 GB)..."
    docker exec ollama ollama pull $model
    if ($LASTEXITCODE -ne 0) { Stop-WithError "$model could not be downloaded." }
}

Write-Host '3. Job search apps'
$composeArgs = @('compose', 'up', '-d')
if ($Build -or -not (Test-Command 'docker image inspect dallas-lead-job-search:local')) {
    # The app image copies in the jar, so the jar has to be built first.
    & .\gradlew.bat bootJar
    if ($LASTEXITCODE -ne 0) { Stop-WithError 'The app did not build. Nothing was redeployed.' }
    $composeArgs += '--build'
}
& docker $composeArgs
if ($LASTEXITCODE -ne 0) { Stop-WithError 'The apps could not be started.' }
Wait-Until 'API' 120 { Test-Url 'http://localhost:8081/actuator/health' }
Wait-Until 'Dashboard' 60 { Test-Url $dashboard }

Write-Host ''
Write-Host "Dashboard  $dashboard"
Write-Host 'API        http://localhost:8081/api/v1/jobs'
Write-Host 'pgAdmin    http://localhost:5050'
if (-not $NoBrowser) { Start-Process $dashboard }
exit 0
