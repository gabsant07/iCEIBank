# Evidências reais — Sprint 4

Execução em 06/12/2026, horário America/Sao_Paulo. Nenhuma captura de tela foi fabricada.

- `validacao-integrada.txt`: três JVMs isoladas, H2 durável, quedas abruptas e reinícios. Inclui os cinco cenários do roteiro, queda antes de aplicar, COMMIT parcialmente entregue, preservação das reservas no bloqueio, soma após recuperação, SNS/Lambda/API e reenvio da outbox após parada da nuvem. As mensagens de conexão recusada durante as esperas são esperadas nos reinícios; a execução termina com aprovação.
- `validacao-compose.txt`: três containers saudáveis e líder 2, endpoint público de saúde, 401 sem token interno, saldo preservado após restart, COMMIT, ABORT HTTP 422 com motivo e consulta ao vivo das transações.
- `receipt-*.json`: respostas reais do API Gateway/Lambda para COMMIT e ABORT; `receipt-outbox-recovery.json` é a resposta depois da retomada da nuvem.
- `prepared-bloqueado.json`: participação PREPARED enquanto a coordenadora original estava parada.
- `backend-tests.json`: resultados extraídos dos relatórios JUnit: 36 testes, zero falhas/erros.
- `node-tests.txt`: quatro testes serverless e um de reconstrução de logs.
- `flutter-analyze.txt`, `flutter-tests.txt`: análise sem problemas e sete testes aprovados.
- `frontend-build.txt`: build de produção React/Vite aprovado.

O QA de nuvem usou **LocalStack community 4.12**, porta 4567, Lambdas Node.js 22 realmente executadas em containers. A imagem atual padrão do Compose não foi validada com token; depende de `LOCALSTACK_AUTH_TOKEN` configurado pelo usuário. No teste, o reinício do emulador apagou recursos: o bootstrap os recriou e a outbox reenviou o evento. O teste final passou.

## Capturas exigidas pelo professor — ainda pendentes

As transcrições acima comprovam execuções, mas não substituem os prints com `Get-Date` visível. O roteiro enumera os seguintes 13 nomes, embora o checklist mencione 12:

| Arquivo | Conteúdo a capturar |
|---|---|
| `compose-up.png` | `docker compose ps` com três agências saudáveis |
| `persistencia-volume.png` | saldo antes/depois do restart |
| `token-interno-401.png` | rota interna negada sem segredo |
| `2pc-commit.png` | decisão e aplicação nas duas pontas |
| `2pc-abort.png` | ABORT sem efeitos residuais |
| `falha-participante.png` | queda após voto e resolução |
| `falha-coordenador.png` | queda antes da decisão e aborto presumido |
| `bloqueio.png` | PREPARED, reservado e saque recusado |
| `transacoes-js.png` | consulta ao vivo dos papéis e estados |
| `localstack-saude.png` | saúde dos serviços do emulador |
| `comprovante-s3-dynamo.png` | objeto S3 e item DynamoDB |
| `api-comprovante.png` | consulta por txId no API Gateway |
| `nuvem-fora-do-ar.png` | transferência concluída com nuvem parada |

Use o guia `docs/SPRINT4.md` para reproduzir. Segredos e JWT não devem aparecer nas capturas. Não apresentar o teste legado como validação da imagem LocalStack atual.
