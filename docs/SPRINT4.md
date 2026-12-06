# Sprint 4 — transações distribuídas

O backend permanece em Java 21/Spring Boot. A líder Bully coordena o 2PC; cada agência persiste contas, reservas, participações, decisões, relógio vetorial e outbox no seu H2. Transações locais do banco substituem a escrita atômica de JSON do exemplo do roteiro.

## Executar

Na raiz do repositório, com Docker Desktop em execução:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
```

Preencha `INTERNAL_API_KEY` com um segredo compartilhado e `JWT_SECRET` com um segredo longo. Se o arquivo `.env` já existir, preserve os valores. Esses segredos não devem ser versionados. Depois:

```powershell
docker compose up --build -d
docker compose ps
```

Agências: `http://localhost:8581`, `8582`, `8583`; RabbitMQ Management: `http://localhost:15672` (credencial local de laboratório: `iceibank` / `iceibank-local`). `GET /saude` e `GET /bully/lider` são públicos. O web e Flutter continuam usando a API existente. Para Android Emulator, use o host `10.0.2.2` nas URLs do app. Login inicial de laboratório: `admin` / `admin123`.

```powershell
$login = Invoke-RestMethod http://localhost:8581/api/auth/login -Method Post -ContentType application/json -Body '{"username":"admin","password":"admin123"}'
$h = @{ Authorization = "Bearer $($login.token)" }
Invoke-RestMethod http://localhost:8581/api/transfers -Method Post -Headers $h -ContentType application/json -Body '{"sourceAccount":3,"destinationAccount":4,"amount":10}'
```

As contas iniciais 3 e 4 pertencem às agências 0 e 1. Qualquer agência autenticada pode receber a transferência e encaminhá-la à líder. A API continua usando `sourceAccount`, `destinationAccount` e `amount`; responde com `txId`, `resultado`, `status` e, no aborto, `motivos`. COMMIT decidido pode permanecer `status=PENDING` até as confirmações: não repita a operação. ABORT retorna 422. Uma resposta 503 perdida pode esconder uma decisão já durável; consulte o estado antes de reenviar. Ainda não existe chave de idempotência do pedido do cliente.

## Estado e recuperação

`POST /2pc/preparar`, `POST /2pc/decidir`, `POST /2pc/coordenar`, `GET /2pc/status/{txId}` e `GET /2pc/transacoes` exigem `x-token-interno` (também aceitam `X-Agency-Key`). Os POSTs do Bully usam o mesmo segredo. JWT permanece obrigatório nas rotas bancárias públicas. Autenticação de usuário não constitui autorização por titular da conta; o modelo de laboratório mantém usuários administrativos.

O participante grava PREPARED e reserva antes de responder SIM. COMMIT/ABORT duplicados não repetem saldo. O coordenador grava a decisão antes de entregar e reenvia até obter confirmação. Na inicialização, uma coordenação sem decisão vira ABORT antes da agência aceitar tráfego. Um participante em dúvida consulta o coordenador original, mesmo depois de outra agência vencer a eleição. Sem ele, a reserva fica bloqueada: é uma limitação intencional do 2PC.

```powershell
$env:TOKEN_INTERNO = '<mesmo INTERNAL_API_KEY do .env>'
node codigo/scripts/transacoes.js
```

O modo padrão consulta as três agências ao vivo. `AGENCY_URLS` aceita URLs separadas por vírgula. Para reconstruir logs copiados dos volumes: `node codigo/scripts/transacoes.js <diretorio-dos-jsonl>`. A ordem por horário é apresentação; os vetores preservam causalidade.

## Testes de falha

As variáveis `FALHA_2PC_0`, `_1`, `_2` no Compose aceitam `participante-apos-votar`, `participante-antes-de-aplicar`, `coordenador-antes-de-decidir`, `coordenador-apos-decidir`. Um marcador `.fault-*` no volume dispara cada ponto apenas uma vez. O processo termina abruptamente e `restart: on-failure` o recupera. Para observar bloqueio prolongado, pare a coordenadora imediatamente após a queda e só depois a reinicie. A nova líder não resolve as transações da anterior.

O script automatizado usa JAR e três processos isolados, discos próprios em `codigo/target/sprint4-qa-*`, broker de teste e portas 18480–18482. Não aponta para as contas do Compose:

```powershell
cd codigo
.\mvnw.cmd package
$env:RABBITMQ_URL = 'amqp://usuario:senha@localhost:5684/%2F'
.\scripts\validar-sprint4.ps1
```

Para testar nuvem real emulada, acrescente `-CloudEndpoint`, `-ReceiptApiBase`; `-CloudContainerName` habilita parar/reiniciar somente o LocalStack de teste e recriar seus recursos efêmeros. O script verifica conservação da soma **após estabilização** e liberação das reservas. Entre aplicações locais do COMMIT, leituras independentes das agências podem ver um saldo transitório; 2PC não fornece leitura distribuída isolada.

## Comprovantes e funcionalidade extra

Execute `npm --prefix cloud ci`, `npm --prefix cloud test` e `npm --prefix cloud run package`. Preencha no `.env` o token da sua conta LocalStack, `CLOUD_ENABLED=true` e `SNS_TOPIC_ARN=arn:aws:sns:us-east-1:000000000000:iceibank-transacoes`. Depois:

```powershell
docker compose --profile nuvem up --build -d
docker compose exec localstack python3 /scripts/setup.py
```

O bootstrap cria SNS → SQS → Lambda `gerar-comprovante` → S3/DynamoDB, e API Gateway → Lambda `consultar-comprovante`. Ele imprime a URL de consulta; substitua `<txId>` pelo identificador retornado pela transferência. Retorna 404 até haver comprovante e 200 depois da geração. Reexecute o bootstrap após reinícios que apaguem o estado do emulador. A configuração usa uma rede Docker comum para os containers Lambda.

**Extra: outbox durável.** O evento é gravado no mesmo commit local da decisão bancária. Um scheduler publica depois, com backoff persistido. Se SNS estiver fora do ar ou a coordenadora cair antes de publicar, o evento permanece para reenvio. O consumidor trata duplicatas por txId e hash, com gravações condicionais, e informa falhas parciais do lote. Contas e valores são serializados como strings nos eventos Java para evitar arredondamento em JavaScript.

O fluxo foi testado com execução real das Lambdas em containers usando LocalStack community **4.12** e, depois, a imagem atual **2026.11.2:6cefdf59**, com licença ativada pelo token local. Na versão atual passaram COMMIT/ABORT com comprovantes, os cenários de falha, bloqueio e reenvio da outbox após parada/retorno da nuvem. O bootstrap usa um lock no container para serializar o ready hook e chamadas manuais simultâneas. Veja [documentação oficial do token](https://docs.localstack.cloud/aws/getting-started/auth-token/). O endpoint público de comprovantes serve ao laboratório local; uma implantação pública exige autorização por titular.

## Parar

```powershell
docker compose --profile nuvem down
```

Os volumes nomeados são preservados. Não use `down -v` se quiser conservar contas, decisões e reservas.

## Evidências

Consulte `evidencias/sprint4/README.md`. As 13 capturas mostram um terminal com Get-Date, consultas reais e trechos das transcrições/logs dos testes; cada fonte é identificada, com hashes no manifesto. Elas não são imagens desenhadas de resultados nem afirmam mostrar a queda ocorrendo naquele instante. A execução completa na imagem atual está em `validacao-localstack-atual.txt`. Nenhum commit é criado automaticamente pelos scripts.
