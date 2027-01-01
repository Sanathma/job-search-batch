<#
Tests, builds and deploys the current code, then opens the dashboard.
The running version is left alone if the tests or the build fail.

  .\deploy-apps.ps1             Test, build and deploy the code on this PC
  .\deploy-apps.ps1 -Pull       Get the latest code from GitHub first
  .\deploy-apps.ps1 -SkipTests  Build and deploy without running the tests
  .\deploy-apps.ps1 -NoBrowser  Do not open the dashboard
#>
param([switch]$Pull, [switch]$SkipTests, [switch]$NoBrowser)

Set-Location $PSScriptRoot

function Stop-WithError($message) {
    Write-Host "ERROR: $message" -ForegroundColor Red
    exit 1
}

if ($Pull) {
    Write-Host 'Getting the latest code'
    git pull --ff-only
    if ($LASTEXITCODE -ne 0) { Stop-WithError 'The latest code could not be pulled. Nothing was deployed.' }
}
Write-Host "Deploying branch $(git branch --show-current) at $(git log -1 --format='%h %s')"
if (git status --porcelain) { Write-Host '  Including changes that are not committed' -ForegroundColor Yellow }

if (-not $SkipTests) {
    Write-Host 'Running tests'
    # The mocking library does not officially support Java 26 yet; this lets it run there.
    $previousOptions = $env:JAVA_TOOL_OPTIONS
    $env:JAVA_TOOL_OPTIONS = "$previousOptions -Dnet.bytebuddy.experimental=true".Trim()
    & .\gradlew.bat test --console=plain
    $testResult = $LASTEXITCODE
    $env:JAVA_TOOL_OPTIONS = $previousOptions
    if ($testResult -ne 0) { Stop-WithError 'The code did not compile or a test failed. Nothing was deployed.' }
    Write-Host '  Tests passed' -ForegroundColor Green
}

Write-Host 'Building and deploying'
& "$PSScriptRoot\start-apps.ps1" -Build -NoBrowser:$NoBrowser
exit $LASTEXITCODE
