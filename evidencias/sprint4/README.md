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

O primeiro QA de nuvem usou **LocalStack community 4.12**, porta 4567, Lambdas Node.js 22 realmente executadas em containers. Depois foi validada a imagem atual **2026.11.2:6cefdf59**, porta 4566, com licença ativada e token somente no `.env`. `validacao-localstack-atual.txt` registra a execução completa aprovada entre 19:59 e 20:01. `localstack-atual.json` registra a versão e a ativação, sem credenciais. `receipt-outbox-recovery-atual.json` é o comprovante da retomada nessa versão.

Na validação atual, o ready hook e o script de teste tentaram inicializar recursos simultaneamente. O bootstrap passou a usar lock exclusivo no container; após a correção, o teste completo, incluindo parada/retorno e reenvio da outbox, passou.

## Capturas exigidas pelo professor — concluídas

Os 13 PNGs são capturas reais da tela com terminal e `Get-Date`, sem edição da imagem. O terminal exibe consultas efetivamente executadas e trechos de logs/transcrições dos testes atuais, identificados como transcrição quando aplicável. São registros da exibição desses resultados, não uma alegação de que a queda aconteceu no instante da captura. As saídas exibidas estão em `capturas-fontes/`; `capturas-manifest.json` registra os hashes das fontes e imagens. O roteiro enumera 13 nomes, embora o checklist mencione 12:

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

Use o guia `docs/SPRINT4.md` para reproduzir. Segredos e JWT não aparecem nas capturas. Os arquivos legados foram preservados e não são apresentados como resultados da versão atual.
