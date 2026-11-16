param(
    [ValidateRange(1024, 65533)][int]$BasePort = 18080,
    [switch]$PauseForEvidence,
    [switch]$ManualSession
)

# Use a dedicated broker/vhost. This test sends real messages to the agency queues.
$ErrorActionPreference = 'Stop'
if (-not $env:RABBITMQ_URL) { throw 'Defina RABBITMQ_URL de um broker/vhost isolado para QA.' }
Add-Type -AssemblyName System.Net.Http
$project = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $project 'target/iceibank-0.0.1-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Empacote o backend antes: .\codigo\mvnw.cmd -f codigo/pom.xml package' }
$runId = (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
$run = Join-Path $project "target/sprint3-qa-$runId"
New-Item -ItemType Directory -Path $run | Out-Null
$processes = @{}
$tokens = @{}
$client = [System.Net.Http.HttpClient]::new()
$client.Timeout = [TimeSpan]::FromSeconds(6)

function Assert-QA([bool]$Condition, [string]$Label) {
    if (-not $Condition) { throw "FALHOU: $Label" }
    Write-Host "PASS: $Label"
}

function Show-EvidenceCheckpoint([string]$File) {
    if ($PauseForEvidence) {
        Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
        [void](Read-Host "Capture $File e pressione Enter para continuar")
    }
}

function Start-Agency([int]$Id, [string]$Phase = 'inicial') {
    $port = $BasePort + $Id
    $arguments = @('-jar', ('"{0}"' -f $jar), "--server.port=$port", "--AGENCY_ID=$Id",
        ('"--spring.datasource.url=jdbc:h2:file:{0}/bank-{1};WRITE_DELAY=0"' -f $run, $Id),
        ('"--bank.event-directory={0}"' -f $run))
    $arguments += @(0..2 | ForEach-Object { "--AGENCY_${_}_URL=http://127.0.0.1:$($BasePort + $_)" })
    $processes[$Id] = Start-Process java -ArgumentList $arguments -WorkingDirectory $project -PassThru `
        -WindowStyle Hidden -RedirectStandardOutput "$run/agency-$Id-$Phase.log" -RedirectStandardError "$run/agency-$Id-$Phase.err"
}

function Stop-Agency([int]$Id) {
    $process = $processes[$Id]
    if ($process -and -not $process.HasExited) {
        Stop-Process -Id $process.Id
        if (-not $process.WaitForExit(5000)) { throw "Agencia $Id nao encerrou." }
    }
}

function New-QaRequest([int]$Id, [string]$Path, [string]$Method, $Body = $null, [switch]$Anonymous) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method),
        "http://127.0.0.1:$($BasePort + $Id)$Path")
    if (-not $Anonymous -and $tokens.ContainsKey($Id)) {
        $request.Headers.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $tokens[$Id])
    }
    if ($null -ne $Body) {
        $payload = ConvertTo-Json -InputObject $Body -Compress -Depth 8
        $request.Content = [System.Net.Http.StringContent]::new($payload, [Text.Encoding]::UTF8, 'application/json')
    }
    return $request
}

function Read-QaResponse($Task) {
    $response = $Task.GetAwaiter().GetResult()
    try {
        $raw = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $body = if ($raw) { try { ConvertFrom-Json $raw } catch { $raw } }
        return [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $body }
    } finally { $response.Dispose() }
}

function Call-Qa([int]$Id, [string]$Path, [string]$Method = 'GET', $Body = $null, [switch]$Anonymous) {
    $request = New-QaRequest $Id $Path $Method $Body -Anonymous:$Anonymous
    try { return Read-QaResponse ($client.SendAsync($request)) } finally { $request.Dispose() }
}

function Wait-Qa([string]$Label, [scriptblock]$Condition, [int]$Seconds = 35) {
    $deadline = [System.Diagnostics.Stopwatch]::StartNew()
    do {
        if (& $Condition) { Write-Host "PASS: $Label"; return }
        Start-Sleep -Milliseconds 350
    } while ($deadline.Elapsed.TotalSeconds -lt $Seconds)
    throw "Tempo esgotado: $Label"
}

function Wait-Login([int]$Id) {
    Wait-Qa "JWT no ar para agencia $Id" {
        if ($processes[$Id].HasExited) { throw "Agencia $Id encerrou; consulte $run" }
        try { $login = Call-Qa $Id '/api/auth/login' 'POST' @{username='admin'; password='admin123'} -Anonymous }
        catch { return $false }
        if ($login.Status -ne 200 -or -not $login.Body.token) { return $false }
        $tokens[$Id] = $login.Body.token
        return $true
    }
}

function Wait-Leader([int]$Leader, [int[]]$Members) {
    Wait-Qa "agencias [$($Members -join ',')] convergiram para lider $Leader" {
        foreach ($id in $Members) {
            try { $view = Call-Qa $id '/bully/lider' -Anonymous } catch { return $false }
            if ($view.Status -ne 200 -or $id -ne $view.Body.idAgencia -or $Leader -ne $view.Body.liderAtual) { return $false }
        }
        return $true
    }
    foreach ($id in $Members) { (Call-Qa $id '/bully/lider' -Anonymous).Body | ConvertTo-Json -Compress | Write-Host }
}

function Read-Account([int]$Id, [long]$Account) {
    $response = Call-Qa $Id "/api/accounts/$Account"
    if ($response.Status -ne 200) { throw "Conta ${Account}: consulta retornou HTTP $($response.Status)" }
    return $response.Body
}

function New-OfflineOperation($Account, [string]$Kind, [decimal]$Amount) {
    return @{ operacaoId=[guid]::NewGuid(); tipo=$Kind; valor=$Amount; vetorConhecido=@($Account.vetorAtual) }
}

function Get-LogTicks($Timestamp) {
    # Java Instant may have 9 fractional digits; PowerShell parses only up to 7
    # into DateTime, leaving longer values as strings in the same event stream.
    if ($Timestamp -is [DateTime]) { return $Timestamp.ToUniversalTime().Ticks }
    $timestamp100ns = $Timestamp -replace '(\.\d{7})\d+(?=Z$)', '$1'
    return [DateTimeOffset]::Parse($timestamp100ns, [Globalization.CultureInfo]::InvariantCulture).UtcTicks
}

# The full PowerShell host command can contain the broker URI when invoked in
# automation. The minimal header omits the host command and environment details.
Start-Transcript -Path "$run/validacao.txt" -UseMinimalHeader | Out-Null
try {
    Write-Host "Artefatos de QA: $run"
    Write-Host '=== ELEICAO INICIAL ==='
    Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
    0..2 | ForEach-Object { Start-Agency $_ }
    0..2 | ForEach-Object { Wait-Login $_ }
    Wait-Leader 2 @(0,1,2)
    if ($ManualSession) {
        foreach ($id in 0..2) { Write-Host "Agencia $id em http://127.0.0.1:$($BasePort + $id), PID $($processes[$id].Id)" }
        [void](Read-Host 'Ambiente isolado pronto. Pressione Enter para encerrar')
        return
    }
    Show-EvidenceCheckpoint 'eleicao-inicial.png'
    Assert-QA ((Call-Qa 0 '/api/accounts/3' -Anonymous).Status -eq 401) 'JWT exigido para contas'
    Assert-QA ((Call-Qa 0 '/bully/coordenador' 'POST' @{liderId=2;vetorEnvio=@(0,0,1)} -Anonymous).Status -in @(401,403)) `
        'anuncio de coordenador exige autenticacao interna'

    Write-Host '=== FAILOVER E RETORNO ==='
    Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
    Stop-Agency 2
    Write-Host 'Agencia 2 interrompida.'
    Wait-Leader 1 @(0,1)
    Start-Agency 2 'retorno'
    Wait-Login 2
    Wait-Leader 2 @(0,1,2)
    Show-EvidenceCheckpoint 'failover.png'

    Write-Host '=== CONFLITO NA SINCRONIZACAO ==='
    Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
    $snapshot = Read-Account 0 3
    Assert-QA ($snapshot.vetorAtual.Count -eq 3) 'saldo inclui vetor da agencia'
    $old = New-OfflineOperation $snapshot 'DEPOSITO' 11
    $external = Call-Qa 0 '/api/accounts/3/deposits' 'POST' @{amount=6}
    Assert-QA ($external.Status -eq 200) 'deposito online modifica conta'
    $conflict = Call-Qa 0 '/api/accounts/3/sincronizar' 'POST' $old
    Assert-QA ($conflict.Status -eq 409) 'vetor anterior rejeitado com HTTP 409'
    Write-Host "HTTP $($conflict.Status)"
    $conflict.Body | ConvertTo-Json -Depth 8 | Write-Host
    Assert-QA ($conflict.Body.vetorAtual.Count -eq 3 -and $conflict.Body.contaAtual.balance -eq ($snapshot.balance + 6)) `
        '409 inclui saldo confirmado e vetor atualizado'
    Assert-QA ((Read-Account 0 3).balance -eq ($snapshot.balance + 6)) 'conflito nao modificou saldo'
    Show-EvidenceCheckpoint 'conflito-sincronizacao.png'

    Write-Host '=== LEITURAS SEGUIDAS E RETENTATIVA ==='
    $fresh = Read-Account 0 3
    # Cross a heartbeat interval before synchronizing, and exercise both read paths.
    1..8 | ForEach-Object {
        Assert-QA ((Call-Qa 0 '/bully/lider' -Anonymous).Body.liderAtual -eq 2) 'lider estavel durante polling'
        Assert-QA (((Read-Account 0 3).vetorAtual -join ',') -eq ($fresh.vetorAtual -join ',')) 'consulta nao move o vetor'
        Start-Sleep -Milliseconds 500
    }
    $old.vetorConhecido = @($fresh.vetorAtual)
    $retry = Call-Qa 0 '/api/accounts/3/sincronizar' 'POST' $old
    Assert-QA ($retry.Status -eq 200 -and $retry.Body.balance -eq ($fresh.balance + 11)) 'operacao revisada aceita com o novo vetor'
    $replay = Call-Qa 0 '/api/accounts/3/sincronizar' 'POST' $old
    Assert-QA ($replay.Status -eq 200 -and $replay.Body.balance -eq $retry.Body.balance) 'reenvio com vetor anterior nao duplica deposito'

    $pending = New-OfflineOperation (Read-Account 0 3) 'SAQUE' 4
    $first = New-QaRequest 0 '/api/accounts/3/sincronizar' 'POST' $pending
    $second = New-QaRequest 0 '/api/accounts/3/sincronizar' 'POST' $pending
    try {
        $firstTask = $client.SendAsync($first)
        $secondTask = $client.SendAsync($second)
        $parallelA = Read-QaResponse $firstTask
        $parallelB = Read-QaResponse $secondTask
        Assert-QA ($parallelA.Status -eq 200 -and $parallelB.Status -eq 200) 'solicitacoes simultaneas respondem com sucesso para a mesma chave'
    } finally { $first.Dispose(); $second.Dispose() }
    Assert-QA ((Read-Account 0 3).balance -eq ($retry.Body.balance - 4)) 'saque concorrente aplicado uma unica vez'
    $changedPayload = $pending.Clone()
    $changedPayload.valor = 5
    Assert-QA ((Call-Qa 0 '/api/accounts/3/sincronizar' 'POST' $changedPayload).Status -eq 409) `
        'reutilizar chave com valor diferente retorna conflito'

    Write-Host '=== REGRESSAO BANCARIA COM RABBITMQ ==='
    $origin = Read-Account 0 3
    $local = Read-Account 0 6
    $remote = Read-Account 1 4
    $withdrawal = Call-Qa 0 '/api/accounts/3/withdrawals' 'POST' @{amount=7}
    Assert-QA ($withdrawal.Status -eq 200 -and $withdrawal.Body.balance -eq ($origin.balance - 7)) 'saque online preservado'
    $localTransfer = Call-Qa 0 '/api/transfers' 'POST' @{sourceAccount=3;destinationAccount=6;amount=9}
    Assert-QA ($localTransfer.Status -eq 200 -and $localTransfer.Body.status -eq 'COMPLETED') 'transferencia local concluida'
    Assert-QA ((Read-Account 0 6).balance -eq ($local.balance + 9)) 'destino local recebeu credito'
    $inter = Call-Qa 0 '/api/transfers' 'POST' @{sourceAccount=3;destinationAccount=4;amount=25}
    Assert-QA ($inter.Status -eq 200 -and $inter.Body.status -eq 'PUBLISHED') 'transferencia remota publicada no RabbitMQ'
    Wait-Qa 'destino remoto recebeu credito pelo RabbitMQ' { (Read-Account 1 4).balance -eq ($remote.balance + 25) }
    Assert-QA ((Read-Account 0 3).balance -eq ($origin.balance - 7 - 9 - 25)) 'origem conserva saldo esperado'
    $beforeRestart = Read-Account 1 4
    $persisted = New-OfflineOperation $beforeRestart 'DEPOSITO' 2
    $confirmed = Call-Qa 1 '/api/accounts/4/sincronizar' 'POST' $persisted
    Assert-QA ($confirmed.Status -eq 200 -and $confirmed.Body.balance -eq ($beforeRestart.balance + 2)) `
        'deposito confirmado antes da reinicializacao'
    Stop-Agency 1
    $queued = Call-Qa 0 '/api/transfers' 'POST' @{sourceAccount=3;destinationAccount=4;amount=19}
    Assert-QA ($queued.Status -eq 200 -and $queued.Body.status -eq 'PUBLISHED') 'credito retido no broker com destino desligado'
    Start-Agency 1 'regressao-rabbitmq'
    Wait-Login 1
    Wait-Qa 'H2 preservou saldo e RabbitMQ entregou credito apos retorno' { (Read-Account 1 4).balance -eq ($confirmed.Body.balance + 19) }
    $replayedAfterRestart = Call-Qa 1 '/api/accounts/4/sincronizar' 'POST' $persisted
    Assert-QA ($replayedAfterRestart.Status -eq 200 -and $replayedAfterRestart.Body.balance -eq ($confirmed.Body.balance + 19)) `
        'H2 preservou recibo idempotente apos reinicializacao e novo credito'

    Write-Host '=== HISTORICO DE LIDERANCA ==='
    Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
    $history = & node (Join-Path $PSScriptRoot 'historico-lideranca.js') $run
    $history | Set-Content "$run/historico-lideranca.txt"
    $history | Write-Host
    Assert-QA ($LASTEXITCODE -eq 0) 'historico processa logs de tres agencias'
    $events = @(Get-ChildItem -LiteralPath $run -Filter 'eventos-agencia-*.jsonl' | ForEach-Object {
        Get-Content -LiteralPath $_.FullName | Where-Object { $_ } | ForEach-Object { ConvertFrom-Json $_ }
    } | Sort-Object { Get-LogTicks $_.wallClock })
    Assert-QA (@($events | Where-Object type -eq 'ELEICAO_INICIADA').Count -ge 3) 'logs registram eleicoes'
    Assert-QA (@($events | Where-Object type -eq 'LIDER_NAO_RESPONDEU').Count -gt 0) 'logs registram queda detectada'
    $leaders = @($events | Where-Object type -eq 'TORNOU_LIDER' | ForEach-Object agencyId) -join ','
    Assert-QA ($leaders -match '2(?:,\d)*,1(?:,\d)*,2') 'eventos confirmam a sequencia observada 2 -> 1 -> 2'
    Write-Host "Lideres autodeclarados no log: $leaders"
    Show-EvidenceCheckpoint 'historico-lideranca.png'
} finally {
    foreach ($id in @($processes.Keys)) { Stop-Agency $id }
    $client.Dispose()
    Stop-Transcript | Out-Null
}
