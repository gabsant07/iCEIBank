# iCEIBank — Sprint 3

O mesmo backend Java roda em três agências, cada uma com seu H2. O RabbitMQ continua cuidando dos créditos remotos e o React continua usando a API REST. A liderança Bully é informativa: ela não muda a propriedade das contas, não redireciona operações e não participa de 2PC.

## Executar no Windows

Use JDK 21 ou superior, Node.js compatível com o projeto web, PowerShell, RabbitMQ e Flutter com ferramentas Android. Para o CloudAMQP, copie a **AMQP URL** e configure-a no terminal, mantendo a credencial fora do Git. Para teste local isolado:

```powershell
docker run -d --name iceibank-sprint3-local -p 127.0.0.1:5683:5672 -p 127.0.0.1:15683:15672 rabbitmq:4-management
$env:RABBITMQ_URL = 'amqp://guest:guest@localhost:5683/%2F'
.\codigo\mvnw.cmd -f codigo/pom.xml package
.\codigo\scripts\start-complete-project.ps1
```

O React responde em `localhost:5173` e as agências em `8080–8082`. Use `stop-agencies.ps1` para parar as agências; para parar o frontend, encerre o Vite. Se preferir um terminal por agência, execute `.\codigo\scripts\run-agency.ps1 -AgencyId 0 -Port 8080` e repita para 1/8081 e 2/8082. Ao mudar portas, configure **as três** variáveis `AGENCY_0_URL`, `AGENCY_1_URL`, `AGENCY_2_URL` antes de iniciar os processos. Use o mesmo `INTERNAL_API_KEY` em todas.

```powershell
Set-Location app_mobile
flutter doctor
flutter devices
flutter pub get
flutter run -d <ID_DO_DISPOSITIVO>
```

O emulador Android acessa o host via `10.0.2.2`. O app assume as portas 8080–8082. Para outra configuração, passe `--dart-define=AGENCY_0_URL=http://10.0.2.2:18080` e os equivalentes para as outras duas agências. Em um aparelho físico, use o IP alcançável do computador ou `adb reverse` com URLs de loopback. HTTP local é configuração de debug; use HTTPS para uma implantação fora do laboratório.

## Testes de aceitação

1. **Eleição:** execute `Get-Date` e consulte `Invoke-RestMethod http://localhost:8080/bully/lider` nas três portas. Deve convergir para 2.
2. **Queda e retorno:** derrube a agência 2. Após o heartbeat, consulte 8080 e 8081: líder 1. Reinicie a 2 e observe a convergência novamente para 2. O app atualiza a liderança automaticamente, inclusive quando precisa consultar outra agência.
3. **Histórico:** execute `node codigo/scripts/historico-lideranca.js`. Opcionalmente, passe o diretório dos logs JSONL. O script mostra declarações e detecções por agências, com horário de parede; declarações transitórias não implicam que todos os nós concordaram.
4. **Online:** entre na agência 0 (ambiente de teste: `admin` / `admin123`). Consulte a conta 3, faça depósito e saque e transfira para 6 (local) ou 4 (remota). Na transferência remota, `PUBLISHED` indica publicação e o crédito é confirmado separadamente na agência 1.
5. **Offline:** consulte a conta 3, desligue a conexão do aparelho e registre um depósito. Confira o saldo provisório e a pendência. Reinicie o app antes de reconectar e confira a persistência. Reconecte e espere a sincronização sem intervenção.
6. **Conflito:** repita o depósito offline e, antes de reconectar, altere o saldo pelo web/API. Ao reconectar, a operação deve parar em conflito e o app deve mostrar o saldo confirmado. Revise antes de reenviar ou descarte.

O comando abaixo executa QA de backend em portas e bancos separados, mas publica mensagens de teste. Use um **broker ou vhost dedicado**:

```powershell
.\codigo\mvnw.cmd -f codigo/pom.xml test
node --test codigo/scripts/vector-order.test.mjs
npm --prefix codigo/frontend ci
npm --prefix codigo/frontend run build
.\codigo\scripts\validar-sprint3.ps1 -PauseForEvidence
Set-Location app_mobile
flutter analyze
flutter test
```

## Contratos e limites

- `GET /bully/lider` é informativo e não altera o relógio. `POST /bully/eleicao` e `POST /bully/coordenador` usam `X-Agency-Key` e `vetorEnvio`. `BULLY_HEARTBEAT_MS`, `BULLY_TIMEOUT_MS` e `BULLY_COORDINATOR_WAIT_MS` configuram os tempos de sondagem, HTTP e espera. Uma rede particionada pode apresentar líderes diferentes temporariamente; a convergência é esperada após estabilização da comunicação.
- `GET /api/accounts/{id}` mantém os campos anteriores e inclui `vetorAtual` sem incrementar o relógio. `POST /api/accounts/{id}/sincronizar` exige JWT e recebe `operacaoId`, `tipo` (`DEPOSITO` ou `SAQUE`), `valor` e `vetorConhecido`. Divergência retorna 409 com saldo e vetor atuais. O recibo é gravado com a mutação, então o mesmo ID não reaplica a operação se a primeira resposta se perder.
- A sincronização compara o vetor da agência inteira. Uma operação em outra conta ou uma eleição pode tornar um snapshot obsoleto. Duas pendências criadas com o mesmo vetor também podem exigir revisão da segunda após a primeira ser confirmada. O app preserva a ordem por conta e não troca automaticamente o vetor de uma operação que já entrou em conflito. Ele só redireciona **consultas de liderança**; operações financeiras usam a agência proprietária. Transferências ficam online.
- O histórico móvel contém as trocas observadas pelo app. Uma troca ocorrida inteiramente entre consultas pode aparecer apenas no histórico dos logs.
