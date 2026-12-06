param(
    [ValidateRange(1024,65533)][int]$BasePort=18480,
    [string]$CloudEndpoint='',
    [string]$TopicArn='arn:aws:sns:us-east-1:000000000000:iceibank-transacoes',
    [string]$ReceiptApiBase='',
    [string]$CloudContainerName=''
)
$ErrorActionPreference='Stop'
if(-not $env:RABBITMQ_URL){throw 'Defina RABBITMQ_URL de um broker/vhost de teste isolado.'}
Add-Type -AssemblyName System.Net.Http
$project=Split-Path -Parent $PSScriptRoot
$jar=Join-Path $project 'target/iceibank-0.0.1-SNAPSHOT.jar'
if(-not(Test-Path -LiteralPath $jar)){throw 'Empacote o backend antes de executar.'}
$run=Join-Path $project ('target/sprint4-qa-'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
New-Item -ItemType Directory -Path $run | Out-Null
$processes=@{}; $tokens=@{}; $starts=@{}
$client=[Net.Http.HttpClient]::new(); $client.Timeout=[TimeSpan]::FromSeconds(35)
function Require([bool]$ok,[string]$description){if(-not $ok){throw "FALHOU: $description"}; Write-Host "PASS: $description"}
function Invoke-Qa([int]$id,[string]$path,[string]$method='GET',$body=$null,[switch]$Internal,[switch]$Anonymous){
    $request=[Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::new($method),"http://127.0.0.1:$($BasePort+$id)$path")
    if($Internal){[void]$request.Headers.TryAddWithoutValidation('X-Agency-Key','Sprint4QaInternalKey2026')}
    elseif(-not $Anonymous -and $tokens.ContainsKey($id)){$request.Headers.Authorization=[Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer',$tokens[$id])}
    if($null -ne $body){$request.Content=[Net.Http.StringContent]::new(($body|ConvertTo-Json -Depth 10 -Compress),[Text.Encoding]::UTF8,'application/json')}
    try{
        $response=$client.SendAsync($request).GetAwaiter().GetResult()
        try{$raw=$response.Content.ReadAsStringAsync().GetAwaiter().GetResult();return @{status=[int]$response.StatusCode;body=$(if($raw){try{ConvertFrom-Json $raw}catch{$raw}})}}finally{$response.Dispose()}
    }finally{$request.Dispose()}
}
function Wait-Qa([string]$label,[scriptblock]$condition,[int]$seconds=45){
    $timer=[Diagnostics.Stopwatch]::StartNew()
    do{try{if(&$condition){Write-Host "PASS: $label";return}}catch{if($timer.Elapsed.TotalSeconds -gt $seconds){throw}};Start-Sleep -Milliseconds 300}while($timer.Elapsed.TotalSeconds -lt $seconds)
    throw "Timeout: $label"
}
function Start-Agency([int]$id,[string]$fault=''){
    $starts[$id]=1+[int]$starts[$id]
    $arguments=@('-jar',('"{0}"' -f $jar),"--AGENCY_ID=$id","--server.port=$($BasePort+$id)",
        '--bank.internal-api-key=Sprint4QaInternalKey2026',
        ('"--spring.datasource.url=jdbc:h2:file:{0}/bank-{1};WRITE_DELAY=0"' -f $run,$id),
        ('"--bank.event-directory={0}"' -f $run))
    $arguments+=@(0..2|ForEach-Object{"--AGENCY_${_}_URL=http://127.0.0.1:$($BasePort+$_)"})
    if($fault){$arguments+="--bank.twopc.fail-point=$fault"}
    if($CloudEndpoint){$arguments+=@('--bank.cloud.enabled=true',"--bank.cloud.endpoint=$CloudEndpoint", "--bank.cloud.topic-arn=$TopicArn")}
    $processes[$id]=Start-Process java -ArgumentList $arguments -WorkingDirectory $project -WindowStyle Hidden -PassThru -RedirectStandardOutput "$run/agency-$id-$($starts[$id]).log" -RedirectStandardError "$run/agency-$id-$($starts[$id]).err"
}
function Stop-Agency([int]$id){if($processes.ContainsKey($id) -and -not $processes[$id].HasExited){Stop-Process -Id $processes[$id].Id;[void]$processes[$id].WaitForExit(5000)}}
function Login([int]$id){
    Wait-Qa "agencia $id disponivel" {
        if($processes[$id].HasExited){throw "Agencia $id encerrou"}
        $response=Invoke-Qa $id '/api/auth/login' POST @{username='admin';password='admin123'} -Anonymous
        if($response.status -eq 200 -and $response.body.token){$tokens[$id]=$response.body.token;return $true};return $false
    }
}
function Leader([int]$leader,[int[]]$members=@(0,1,2)){
    Wait-Qa "lider $leader nas agencias $($members -join ',')" {foreach($id in $members){$r=Invoke-Qa $id '/bully/lider' -Anonymous;if($r.status -ne 200 -or $r.body.liderAtual -ne $leader){return $false}};return $true}
}
function Account([int]$id,[long]$number){$r=Invoke-Qa $id "/api/accounts/$number";if($r.status -ne 200){throw "Conta $number HTTP $($r.status)"};return $r.body}
function Transfer([long]$source,[long]$destination,[decimal]$amount){Invoke-Qa 0 '/api/transfers' POST @{sourceAccount=$source;destinationAccount=$destination;amount=$amount}}
function Sum(){[decimal](Account 0 3).balance+[decimal](Account 1 4).balance}
function TxRows([int]$id){$r=Invoke-Qa $id '/2pc/transacoes' -Internal;if($r.status -ne 200){throw "Lista 2PC HTTP $($r.status)"};return $r.body}
function TxStatus([int]$id,[string]$tx){$r=Invoke-Qa $id "/2pc/status/$tx" -Internal;if($r.status -ne 200){throw "Status 2PC HTTP $($r.status)"};return $r.body}
function Check-Sum([decimal]$expected,[string]$label){Require ((Sum) -eq $expected) $label}
Start-Transcript -Path "$run/validacao.txt" -UseMinimalHeader|Out-Null
try{
    Write-Host "Get-Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')"
    Write-Host "Artefatos reais: $run"
    0..2|ForEach-Object{Start-Agency $_};0..2|ForEach-Object{Login $_};Leader 2
    Require ((Invoke-Qa 0 '/api/accounts/3' -Anonymous).status -eq 401) 'JWT protege contas'
    $total=Sum
    Write-Host '=== CENARIO 1: COMMIT NORMAL ==='
    $source=Account 0 3;$destination=Account 1 4
    $commit=Transfer 3 4 25
    $commit|ConvertTo-Json -Depth 8|Write-Host
    Require ($commit.status -eq 200 -and $commit.body.status -eq 'COMPLETED') 'transferencia 2PC concluida'
    Require ((Account 0 3).balance -eq ($source.balance-25) -and (Account 1 4).balance -eq ($destination.balance+25)) 'debito e credito aplicados'
    Check-Sum $total 'COMMIT conserva soma de saldos'
    Write-Host '=== CENARIO 2: ABORT POR SALDO INSUFICIENTE ==='
    $abort=Transfer 3 4 999999
    Require ($abort.body.status -eq 'ABORTED') 'saldo insuficiente aborta'
    Check-Sum $total 'ABORT nao altera saldos'
    if($ReceiptApiBase){
        foreach($decision in @($commit,$abort)){
            $id=$decision.body.txId
            Wait-Qa "recibo cloud real para $id" {
                $receipt=Invoke-WebRequest "$ReceiptApiBase/$id" -SkipHttpErrorCheck
                if($receipt.StatusCode -ne 200){return $false}
                $receipt.Content|Set-Content "$run/receipt-$id.json"
                return ($receipt.Content|ConvertFrom-Json).resultado -eq $decision.body.resultado
            } 90
        }
    }
    Write-Host '=== CENARIO 3: PARTICIPANTE INDISPONIVEL ==='
    Stop-Agency 1
    $missing=Transfer 3 4 11
    Require ($missing.body.status -eq 'ABORTED') 'participante ausente causa ABORT'
    Start-Agency 1;Login 1;Leader 2
    Check-Sum $total 'retorno de participante preserva soma apos ABORT'
    foreach($fault in @('participante-apos-votar','participante-antes-de-aplicar')){
        Write-Host "=== PARTICIPANTE: $fault ==="
        Stop-Agency 1;Start-Agency 1 $fault;Login 1;Leader 2
        $response=Transfer 3 4 7
        Wait-Qa "queda real em $fault" {$processes[1].HasExited}
        $id=$response.body.txId
        Start-Agency 1;Login 1;Leader 2
        Wait-Qa "participante recupera $fault" {((TxStatus 1 $id)|ConvertTo-Json -Depth 10) -notmatch 'PREPARED'}
        Check-Sum $total "recuperacao $fault conserva soma"
        Require ((Account 0 3).reserved -eq 0 -and (Account 1 4).reserved -eq 0) "sem reservas apos $fault"
    }
    Write-Host '=== CENARIO 4: COORDENADOR CAI APOS PREPARE ==='
    Stop-Agency 2;Start-Agency 2 'AFTER_PREPARE';Login 2;Leader 2
    try{$blocked=Transfer 3 4 20; $blocked|ConvertTo-Json -Depth 8|Write-Host}catch{Write-Host 'Conexao interrompida no crash do coordenador'}
    Wait-Qa 'coordenador interrompido apos PREPARE' {$processes[2].HasExited}
    Leader 1 @(0,1)
    $before=Account 0 3
    $blockedId=(Get-Content -LiteralPath "$run/.fault-AFTER_PREPARE" -Raw).Trim()
    $prepared=TxStatus 0 $blockedId
    $prepared|ConvertTo-Json -Depth 10|Set-Content "$run/prepared-bloqueado.json"
    Require (($prepared|ConvertTo-Json -Depth 10) -match 'PREPARED') 'participante permanece PREPARED sem decisao'
    $withdraw=Invoke-Qa 0 '/api/accounts/3/withdrawals' POST @{amount=$before.balance}
    Require ($withdraw.status -in @(409,422)) 'reserva impede gastar saldo preparado'
    Start-Sleep -Seconds 6
    Require (((TxStatus 0 $blockedId)|ConvertTo-Json -Depth 10) -match 'PREPARED') 'PREPARED nao autoaborta por timeout'
    Start-Agency 2;Login 2;Leader 2
    Wait-Qa 'coordenador original recupera transacao bloqueada' {((TxStatus 0 $blockedId)|ConvertTo-Json -Depth 10) -notmatch 'PREPARED'}
    Check-Sum $total 'recuperacao apos PREPARE conserva soma'
    Write-Host '=== CENARIO 5: COORDENADOR CAI APOS PRIMEIRO COMMIT ==='
    Stop-Agency 2;Start-Agency 2 'AFTER_FIRST_COMMIT';Login 2;Leader 2
    try{$partial=Transfer 3 4 13;$partial|ConvertTo-Json -Depth 8|Write-Host}catch{Write-Host 'Conexao interrompida apos primeiro COMMIT'}
    Wait-Qa 'coordenador interrompido apos primeiro COMMIT' {$processes[2].HasExited}
    $partialId=(Get-Content -LiteralPath "$run/.fault-AFTER_FIRST_COMMIT" -Raw).Trim()
    Start-Agency 2;Login 2;Leader 2
    Wait-Qa 'ambos participantes terminam decisao COMMIT' {((TxStatus 0 $partialId)|ConvertTo-Json -Depth 10) -notmatch 'PREPARED' -and ((TxStatus 1 $partialId)|ConvertTo-Json -Depth 10) -notmatch 'PREPARED'}
    Check-Sum $total 'reenvio idempotente de COMMIT conserva soma'
    Write-Host '=== COORDENADOR CAI APOS DECISAO DURAVEL ==='
    Stop-Agency 2;Start-Agency 2 'coordenador-apos-decidir';Login 2;Leader 2
    try{[void](Transfer 3 4 9)}catch{Write-Host 'Resposta perdida apos decisao'}
    Wait-Qa 'queda apos decisao COMMIT' {$processes[2].HasExited}
    $decisionId=(Get-Content -LiteralPath "$run/.fault-AFTER_DECISION" -Raw).Trim()
    Start-Agency 2;Login 2;Leader 2
    Wait-Qa 'COMMIT duravel entregue apos retorno' {(TxStatus 2 $decisionId).status -eq 'COMPLETED'}
    Check-Sum $total 'decisao duravel conserva soma'
    if($CloudContainerName -and $ReceiptApiBase){
        try{
            & docker stop $CloudContainerName|Out-Null
            if($LASTEXITCODE -ne 0){throw 'Nao foi possivel parar LocalStack de teste'}
            $withoutCloud=Transfer 3 4 3
            Require ($withoutCloud.body.status -eq 'COMPLETED') 'banco conclui com nuvem parada'
            Check-Sum $total 'nuvem fora do ar conserva soma'
        }finally{& docker start $CloudContainerName|Out-Null}
        Wait-Qa 'LocalStack de teste voltou' {
            (Invoke-WebRequest "$CloudEndpoint/_localstack/health" -SkipHttpErrorCheck).StatusCode -eq 200
        } 60
        & docker exec $CloudContainerName python3 /scripts/setup.py|Write-Host
        if($LASTEXITCODE -ne 0){throw 'Falha ao recriar recursos efemeros do LocalStack'}
        $apiId=(& docker exec $CloudContainerName awslocal apigateway get-rest-apis --query 'items[0].id' --output text).Trim()
        $ReceiptApiBase="$CloudEndpoint/restapis/$apiId/dev/_user_request_/comprovantes"
        $id=$withoutCloud.body.txId
        Wait-Qa 'outbox reenvia comprovante depois do retorno da nuvem' {
            $r=Invoke-WebRequest "$ReceiptApiBase/$id" -SkipHttpErrorCheck
            if($r.StatusCode -ne 200){return $false}
            $r.Content|Set-Content "$run/receipt-outbox-recovery.json"
            return ($r.Content|ConvertFrom-Json).resultado -eq 'COMMIT'
        } 180
    }
    $local=Invoke-Qa 0 '/api/transfers' POST @{sourceAccount=3;destinationAccount=6;amount=1}
    Require ($local.body.status -eq 'COMPLETED') '2PC suporta dois participantes na mesma agencia'
    & node (Join-Path $PSScriptRoot 'transacoes.js') $run|Tee-Object -FilePath "$run/transacoes.txt"|Write-Host
    Require ($LASTEXITCODE -eq 0) 'script reconstruiu transacoes reais sem decisoes contraditorias'
    Write-Host 'QA integrado 2PC aprovado. Capturas Android/cloud sao verificacoes separadas.'
}finally{foreach($id in @($processes.Keys)){Stop-Agency $id};$client.Dispose();Stop-Transcript|Out-Null}
