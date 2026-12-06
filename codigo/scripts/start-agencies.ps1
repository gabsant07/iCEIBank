$project = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $project ".runtime"

& (Join-Path $project "mvnw.cmd") -f (Join-Path $project "pom.xml") package
if ($LASTEXITCODE -ne 0) {
    throw "Maven build failed"
}

New-Item -ItemType Directory -Force -Path $runtime | Out-Null

0..2 | ForEach-Object {
    $agency = $_
    $port = 8581 + $agency
    $process = Start-Process powershell -WindowStyle Hidden -PassThru -ArgumentList "-NoExit", "-File", (Join-Path $PSScriptRoot "run-agency.ps1"), "-AgencyId", $agency, "-Port", $port
    Set-Content -Path (Join-Path $runtime "agency-$agency.pid") -Value $process.Id
}

Write-Host "Agencies started on ports 8581, 8582 and 8583."
