# Sprint 3 — acompanhamento

Base: main em 380078e, checkout limpo e equivalente ao ZIP (exceto materialização do vídeo Git LFS). Planejamento apresentado antes da primeira alteração. Sem push.

| Onda | Estado | Resultado |
|---|---|---|
| 1. Análise e planejamento | COMPLETED | Inspeção somente leitura, contratos e riscos mapeados. |
| 2. Desenvolvimento incremental | COMPLETED | Funcionalidades implementadas em commits locais por tarefa. |
| 3. QA | IN_PROGRESS | Backend real e Android validados nos cenários abaixo; regressão visual React pendente. |
| 4. Revisão | IN_PROGRESS | Revisão independente dos contratos e pontos críticos; história móvel testada, sem segunda revisão independente final. |
| 5. Correções e retestes | COMPLETED | Correções de startup, rollback, durabilidade do vetor e proteção do transcript. |
| 6. Integração | IN_PROGRESS | Backend final com broker real; Flutter em Android com backend isolado. |
| 7. Entrega | IMPLEMENTED | Guia, respostas e evidências disponíveis; prints no formato acadêmico ainda pendentes. |

| Tarefa | Dependências | Estado | Commit e validação |
|---|---|---|---|
| S3-01 Eleição Bully | — | COMPLETED | f847c0b; rotas, chave interna e convergência entre três JVMs. |
| S3-02 Heartbeat e failover | 01 | COMPLETED | 5ef2e7f; sequência 2 → 1 → 2 e polling sem alterar vetor. |
| S3-03 Histórico JSONL | 01, 02 | COMPLETED | 22e4efa; logs reais e tratamento de arquivo ausente/incompleto. |
| S3-04 Sincronização | — | COMPLETED | 712685a; 409 sem mutação, replay concorrente e persistência do recibo após reinício. |
| S3-05 Flutter online | 01, 04 | QA_APPROVED | 986a0af; JWT, saldo e failover no Android; APIs de saque/transferência verificadas no backend e roteamento no teste Dart. |
| S3-06 Fila offline | 04, 05 | QA_APPROVED | 249c210; modo avião, reabertura, sincronização automática e conflito com saldo real no Android. |
| S3-07 Histórico no app | 05 | QA_APPROVED | 0636fda; SQLite deduplica polling e isola ambientes; troca 2 → 1 observada no Android. |
| S3-08 QA integrado | 01–07 | QA_APPROVED | fa63f70; 24 Java, 50 verificações integradas, teste Node, build React e 7 Flutter. |
| S3-09 Entrega | 08 | IMPLEMENTED | Guia, respostas, logs e capturas de Android. Pendem as capturas com Get-Date visível em terminal. |

Correções: 6aefdb4 (prontidão Bully e precisão cronológica), 2a02fc8 (rollback/JSONL), 9b09970 (restauração antes de tráfego), cce3abc (vetor Bully durável), b126495 (vetor de envio antes do RabbitMQ), 00642bd (credenciais fora do transcript). Reteste final com vhost dedicado: o primeiro reteste compartilhou filas com a sessão de demonstração e ficou sem o crédito esperado; repetir num vhost separado eliminou a competição entre consumidores.

Não houve reteste visual do React no navegador nesta rodada. Build React aprovado; chamadas HTTP bancárias e JWT verificadas por QA. O npm apontou avisos preexistentes no frontend; dependências web não foram alteradas nesta sprint.
