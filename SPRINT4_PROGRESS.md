# Sprint 4 — execução e revisão

Autorização: implementar e revisar, **sem commit e sem push** até autorização posterior do usuário.

Base: `b01f2c5`. Havia alterações locais em README, configurações de portas 8581–8583, RabbitMQ local, app, scripts e Compose. Elas foram preservadas; o diff final contém tanto a base local quanto a Sprint 4.

| Etapa | Estado | Critério |
|---|---|---|
| Análise do roteiro e código | Concluída | Java/H2 preservados; JWT e relógio vetorial reaproveitados. |
| Participante 2PC | Validado | Reserva e voto duráveis, prepare/decide idempotentes, tombstone para abort conhecido. |
| Coordenador 2PC | Validado | Decisão antes da rede, aborto presumido antes do tráfego, reentrega e consulta ao coordenador original. |
| Containers | Validado | Build e três serviços saudáveis; restart conservou saldo; rotas internas 401 sem segredo. |
| Observabilidade e falhas | Validado | Consulta ao vivo e reconstrução; cinco cenários e pontos adicionais; soma após recuperação e reservas liberadas. |
| Nuvem | Validada na versão legada | SNS → SQS → Lambdas reais → S3/DynamoDB e API Gateway no LocalStack 4.12. Imagem atual depende do token do usuário. |
| Extra: outbox | Validado | Evento no commit da decisão; banco concluiu sem nuvem e comprovante foi reenviado após recriar os recursos efêmeros. |
| Web/Flutter | Checks aprovados | React build; Flutter analyze sem problemas e sete testes; 422 visível e PENDING distinto de conclusão. Nova demonstração Android manual não foi gravada nesta sprint. |
| Documentação e respostas | Concluída | docs/SPRINT4.md e respostas de todas as partes em RESPOSTAS.md. |
| Revisão final | Concluída para o código | 36 testes backend, 5 Node, 7 Flutter; ver índice de evidências e limitações abaixo. |
| Prints do roteiro | Pendentes | As transcrições reais foram salvas; não foram apresentadas como capturas de tela. |
| Commit | Aguardando autorização | Nenhum commit da Sprint 4 criado. |

Diferenças intencionais em relação ao exemplo Node:

- A persistência usa transações H2, e não JSON sobrescrito; saldo, reserva e participação mudam no mesmo commit local.
- O vetor já era durável nas sprints anteriores; essa garantia foi preservada, em vez de fazê-lo voltar a zero.
- As portas existentes deste checkout são 8581–8583.
- A transferência pública conserva `sourceAccount`, `destinationAccount`, `amount` e acrescenta `txId`/`resultado`; as rotas internas seguem o vocabulário do roteiro.
- A funcionalidade extra selecionada é outbox, não a DLQ já entregue na Sprint 2.

Validação final em 06/12/2026: `codigo/target/sprint4-qa-20261206-194537-428/validacao.txt`, copiada para `evidencias/sprint4/validacao-integrada.txt`. Inclui recuperação de participante após voto e antes de aplicar, coordenadora antes/depois da decisão, entrega parcial, bloqueio e retomada da nuvem. O primeiro teste da retomada identificou que o emulador perde recursos ao reiniciar; o script passou a recriá-los e a execução final foi aprovada.

O pacote final foi gerado depois de encerrar as JVMs de teste: no Windows, o JAR em execução impede o rename usado pelo repackage Maven. Os 36 testes passaram; a etapa de empacotamento foi repetida sem mudar o código e concluiu com sucesso. A imagem Docker final foi reconstruída e testada.

Limites de entrega: falta configurar o token LocalStack atual no `.env` e validar essa imagem; faltam as 13 capturas enumeradas no roteiro. Os testes legados e transcrições são identificados corretamente, sem alegar validação desses itens. O protocolo permanece bloqueante e não possui chave de idempotência do pedido público; perda de resposta exige consulta e cuidado antes de repetir. Nenhum arquivo de segredo foi incluído nas evidências.
