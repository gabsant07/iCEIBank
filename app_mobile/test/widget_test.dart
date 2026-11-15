import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:iceibank_mobile/bank_api.dart';
import 'package:iceibank_mobile/main.dart';
import 'package:iceibank_mobile/offline_store.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  testWidgets('faz login e atualiza a líder periodicamente', (tester) async {
    var leader = 2;
    final api = BankApi(
      MockClient((request) async {
        if (request.url.path == '/api/auth/login') {
          return http.Response('{"agencyId":0,"token":"teste"}', 200);
        }
        expect(request.url.path, '/bully/lider');
        return http.Response('{"idAgencia":0,"liderAtual":$leader}', 200);
      }),
      List.generate(
        3,
        (index) => Uri.parse('http://localhost:${8080 + index}'),
      ),
    );
    final store = await tester.runAsync(
      () => OfflineStore.open(
        factory: databaseFactoryFfiNoIsolate,
        filename: inMemoryDatabasePath,
      ),
    );
    await tester.pumpWidget(BankApp(api: api, openStore: () async => store!));
    await tester.enterText(find.byType(TextField).at(0), 'admin');
    await tester.enterText(find.byType(TextField).at(1), 'senha');
    await tester.tap(find.text('Entrar'));
    await tester.pumpAndSettle();
    expect(find.text('Agência 2'), findsOneWidget);
    leader = 1;
    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
    expect(find.text('Agência 1'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
    await tester.runAsync(() => store!.database.close());
  });
}
