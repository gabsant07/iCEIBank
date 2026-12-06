# Comprovantes serverless

O backend Java grava o evento `txId, resultado, idOrigem, idDestino, valor, coordenador, decididaEm` na outbox dentro da mesma transação que persiste a decisão COMMIT/ABORT. O scheduler publica no SNS depois do commit, com repetição e backoff persistidos. Uma confirmação SNS perdida pode gerar duplicidade; a Lambda não sobrescreve comprovantes existentes e o DynamoDB aceita apenas a primeira gravação do txId.

Fluxo: SNS `iceibank-transacoes` → SQS `iceibank-comprovantes` → Lambda `gerar-comprovante` → objeto JSON S3 e metadados DynamoDB. A segunda Lambda `consultar-comprovante` atende `GET /comprovantes/{txId}` pelo API Gateway. Antes da geração, o endpoint retorna 404; falha de armazenamento retorna 503. Mensagens que falham repetidamente seguem para `iceibank-comprovantes-dlq`, sem afetar outras mensagens do lote.

```powershell
npm --prefix cloud ci
npm --prefix cloud test
npm --prefix cloud run package
```

Os ZIPs autocontidos são gerados em `serverless/build/` (ignorado pelo Git). Contêm os clientes AWS SDK utilizados; não dependem da versão de SDK instalada no runtime Lambda. Os handlers usam Node.js 22.

O bootstrap idempotente `localstack/setup.py` usa `awslocal` no container LocalStack. Monte `serverless/build` em `/serverless` e `localstack` em `/scripts`. Rode `python3 /scripts/setup.py` depois que o container estiver pronto. O serviço LocalStack precisa do socket Docker e de uma rede compartilhada com seus containers Lambda; a variável `ICEIBANK_LAMBDA_ENDPOINT` indica o endpoint alcançável de dentro desses containers.

LocalStack atual requer `LOCALSTACK_AUTH_TOKEN`, obtido pelo próprio usuário. Nenhum token deve ser versionado. Um teste na linha legada community é evidência separada e não equivale a validar a imagem atual. Referência: https://docs.localstack.cloud/aws/getting-started/auth-token/

Configuração Java: `bank.cloud.enabled=true`, `bank.cloud.topic-arn`, `bank.cloud.endpoint` para LocalStack e `bank.cloud.region`. O AWS SDK lê as credenciais pela cadeia padrão; em LocalStack use apenas credenciais fictícias. Não use credenciais reais no ambiente de teste. Sem cloud habilitado, as funcionalidades bancárias anteriores continuam disponíveis.

O endpoint público de comprovantes foi criado para laboratório local e retorna dados da operação. Não publique esse API Gateway na AWS real sem adicionar autenticação/autorização e restringir o acesso ao titular. Os papéis Lambda do bootstrap têm permissões limitadas aos recursos específicos usados por cada função; o S3 não é público.
