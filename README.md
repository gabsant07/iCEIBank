# ICEIBank

Projeto de Sistemas Distribuídos — API REST, RabbitMQ, relógio vetorial, frontend React e autenticação JWT. A Sprint 3 acrescenta eleição Bully e um cliente Flutter com sincronização offline. A Sprint 4 adiciona 2PC, reservas duráveis, containers e comprovantes serverless com outbox.

Execução e testes atuais: [guia da Sprint 4](docs/SPRINT4.md).

Consulte o [guia da Sprint 3](docs/SPRINT3.md) para executar as três agências e o app, observar o failover e testar a fila offline.

## Tecnologias

- Java 21
- Spring Boot 3.5
- Maven
- Spring Web, Data JPA, Security e AMQP
- H2
- JWT
- React 19 e Vite 8 no frontend separado

A análise e as instruções da Sprint 2 estão em [docs/SPRINT2.md](docs/SPRINT2.md). A documentação histórica da Sprint 1 está em `docs/EXECUCAO.md` e `docs/CHECKLIST-SPRINT1.md`. O frontend separado está em `codigo/frontend/`.

## Arquitetura

O mesmo JAR roda nas portas 8581, 8582 e 8583, com um H2 próprio por agência. A dona da conta é calculada com `floorMod(accountNumber, 3)`. Na Sprint 4, a líder Bully coordena transferências por 2PC. O consumidor RabbitMQ e a exchange `iceibank.eventos` da Sprint 2 são preservados para compatibilidade, mas a transferência pública passa pelo novo protocolo. Defina `RABBITMQ_URL` para configurar o broker fora dos containers.

## Principais rotas

| Método | Rota | Operação |
| --- | --- | --- |
| POST | `/api/auth/login` | Gerar JWT |
| POST | `/api/accounts` | Criar conta local |
| GET | `/api/accounts/{number}` | Consultar saldo |
| POST | `/api/accounts/{number}/deposits` | Depositar |
| POST | `/api/accounts/{number}/withdrawals` | Sacar |
| GET | `/api/accounts/{number}/history` | Histórico adicional |
| POST | `/api/transfers` | Transferência local ou remota |
| GET | `/api/timeline` | Linha do tempo causal com vetores |

Todas essas rotas, exceto o login, exigem JWT. O console H2 continua público. O endpoint interno antigo retorna 410 depois da validação da chave. Créditos remotos passam pelo RabbitMQ e são idempotentes por UUID. A origem retorna PUBLISHED após confirmação do broker. Falhas de publicação após débito são registradas como INCONSISTENT; não há estorno automático. Veja docs/SPRINT2.md para análise, execução, limites e validação.

## Executar o projeto completo

Com Java 21, Node.js compatível com o Vite e Docker Desktop aberto, execute no PowerShell a partir da raiz do projeto:

```powershell
docker compose up -d --wait
.\codigo\scripts\start-complete-project.ps1
```

O painel do RabbitMQ fica em `http://localhost:15672` (usuário `iceibank`, senha `iceibank-local`). O script gera o backend, abre as três agências e inicia o frontend em `http://localhost:5173`.

O projeto cria automaticamente duas contas por agência para testes. Consulte a tabela de contas e logins em `docs/EXECUCAO.md`.

Para validar automaticamente os itens técnicos e gerar as evidências reais em `evidencias/sprint1`, execute `scripts/validar-sprint1.ps1` depois de iniciar as agências.
