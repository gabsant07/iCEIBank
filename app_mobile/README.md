# iCEIBank Flutter

Cliente Android da Sprint 3. O app usa a API Java existente com JWT por agência. Consulta, depósito, saque e transferências são direcionados à agência dona da conta de origem. O painel de liderança consulta as agências separadamente.

Com o backend em execução, rode `flutter pub get` e `flutter run -d <dispositivo>`. O emulador usa `10.0.2.2:8080–8082`; substitua as URLs com os parâmetros `--dart-define=AGENCY_0_URL=...`, `AGENCY_1_URL` e `AGENCY_2_URL` quando necessário. Use HTTP somente no build de debug em ambiente local.

Execute `flutter analyze` e `flutter test` para verificar o cliente. O [guia da Sprint 3](../docs/SPRINT3.md) descreve a inicialização completa, roteiro de failover e testes offline.
