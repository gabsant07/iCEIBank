# Evidências da Sprint 3

Este diretório separa registros de teste de capturas da demonstração. Os arquivos de texto são saídas de execuções reais; não substituem o requisito de prints com `Get-Date` visível.

Para coletar os quatro prints do backend, abra PowerShell visível na raiz do projeto, aponte `RABBITMQ_URL` para um broker/vhost isolado, empacote o backend e execute `.\codigo\scripts\validar-sprint3.ps1 -PauseForEvidence`. O script pausa nos marcos e indica o nome da captura:

| Captura | Conteúdo esperado |
|---|---|
| `eleicao-inicial.png` | Respostas de liderança das três agências, convergidas para 2. |
| `failover.png` | Parada da agência 2 e convergência automática para 1. |
| `historico-lideranca.png` | Histórico real de eleições, queda e recuperação. |
| `conflito-sincronizacao.png` | HTTP 409 com vetor e estado atualizado da conta. |

Para as capturas do app, deixe o Android e um PowerShell com `Get-Date` lado a lado. Reserve uma conta de teste. Veja o procedimento completo em [docs/SPRINT3.md](../../docs/SPRINT3.md).

| Captura | Conteúdo esperado |
|---|---|
| `app-lider-atual.png` | Painel Flutter com a agência 2 líder. |
| `app-failover.png` | Painel atualizado para a agência 1 sem interação no app. |
| `app-offline.png` | Modo avião e operação pendente, com saldo provisório. |
| `app-sincronizacao.png` | Após reconectar, operação sincronizada sem toque manual. |
| `funcionalidade-adicional.png` | Histórico de trocas observado pelo app. |

Registros anexados:
- backend-qa-extrato.txt, historico-lideranca.txt e testes-java.txt: QA real com 3 processos e RabbitMQ.
- testes-flutter.txt: suíte Flutter executada.
- android-qa.txt e android-*.png: capturas e leitura das telas do emulador. Login e saldo foram verificados; depósito de R$ 10 persistiu após reabrir em modo avião e foi confirmado em R$ 1.510,00 ao reconectar. Ao provocar conflito com um depósito externo de R$ 7, o app mostrou R$ 1.517,00 e manteve o depósito local de R$ 5 em revisão. A liderança atualizou de 2 para 1 e ambas apareceram no histórico.

Os PNGs android-* são capturas diretas do emulador. Para o formato acadêmico, refaça as capturas com o terminal e Get-Date visíveis, conforme a tabela.
