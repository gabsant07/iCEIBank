import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:iceibank_mobile/bank_api.dart';
import 'package:iceibank_mobile/offline_banking.dart';
import 'package:iceibank_mobile/offline_store.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  final agencies = List.generate(
    3,
    (index) => Uri.parse('http://localhost:${8080 + index}'),
  );
  const session = Session('admin', 0, 'jwt');
  late Directory temp;
  late OfflineStore store;
  late String file;

  setUp(() async {
    sqfliteFfiInit();
    temp = await Directory.systemTemp.createTemp('iceibank-offline-');
    file = '${temp.path}/test.db';
    store = await OfflineStore.open(
      factory: databaseFactoryFfiNoIsolate,
      filename: file,
    );
  });

  tearDown(() async {
    await store.database.close();
    await temp.delete(recursive: true);
  });

  Json account(int balance, int version) => {
    'accountNumber': 3,
    'holderName': 'Ana',
    'balance': balance,
    'vetorAtual': [version, 0, 0],
  };

  Future<void> idle(OfflineBanking worker) async {
    final deadline = DateTime.now().add(const Duration(seconds: 2));
    while (worker.syncing && DateTime.now().isBefore(deadline)) {
      await Future<void>.delayed(const Duration(milliseconds: 5));
    }
    expect(worker.syncing, isFalse);
  }

  test(
    'grava em SQLite, restaura após reabrir e sincroniza automaticamente com o mesmo UUID',
    () async {
      var reachable = false;
      var balance = 100;
      final applied = <String>{};
      final attempts = <String>[];
      final api = BankApi(
        MockClient((request) async {
          final data = jsonDecode(request.body) as Json;
          final id = data['operacaoId'] as String;
          attempts.add(id);
          if (!reachable) throw http.ClientException('offline');
          if (applied.add(id)) {
            balance += (data['valor'] as num).round();
            throw http.ClientException('resposta perdida depois do commit');
          }
          return http.Response(jsonEncode(account(balance, 2)), 200);
        }),
        agencies,
      );
      final scope = storageScope(api, session);
      await store.save(
        scope,
        const AccountSnapshot(3, 'Ana', 10000, [1, 0, 0]),
      );

      final first = OfflineBanking(api, session, store);
      addTearDown(first.dispose);
      await first.enqueue(3, 1000, false);
      await idle(first);
      expect(first.provisionalCents, 11000);
      expect(first.operations.single.state, OperationState.pending);
      final id = first.operations.single.id;
      // Close and reopen the physical on-disk database (not a memory cache).
      await store.database.close();
      store = await OfflineStore.open(
        factory: databaseFactoryFfiNoIsolate,
        filename: file,
      );
      expect((await store.operations(scope)).single.id, id);
      expect(
        await store.operations(
          storageScope(api, const Session('other', 0, 'jwt')),
        ),
        isEmpty,
      );

      final reopened = OfflineBanking(
        api,
        session,
        store,
        interval: const Duration(milliseconds: 30),
      );
      addTearDown(reopened.dispose);
      await reopened.start();
      expect(reopened.current!.number, 3);
      reachable = true;
      final deadline = DateTime.now().add(const Duration(seconds: 3));
      while (reopened.operations.single.state != OperationState.synchronized &&
          DateTime.now().isBefore(deadline)) {
        await Future<void>.delayed(const Duration(milliseconds: 15));
      }
      expect(reopened.operations.single.state, OperationState.synchronized);
      expect(applied, {id});
      expect(attempts.toSet(), {id});
      expect(reopened.current!.cents, 11000);
    },
  );

  test(
    '409 conserva fila e saldo real; revisão explícita atualiza o vetor de uma operação',
    () async {
      final attempts = <Json>[];
      final api = BankApi(
        MockClient((request) async {
          final data = jsonDecode(request.body) as Json;
          attempts.add(data);
          if ((data['vetorConhecido'] as List).first == 1) {
            return http.Response(
              jsonEncode({
                'message': 'Vetor desatualizado',
                'vetorAtual': [2, 0, 0],
                'contaAtual': account(120, 2),
              }),
              409,
            );
          }
          return http.Response(jsonEncode(account(125, 3)), 200);
        }),
        agencies,
      );
      final scope = storageScope(api, session);
      await store.save(
        scope,
        const AccountSnapshot(3, 'Ana', 10000, [1, 0, 0]),
      );
      final worker = OfflineBanking(api, session, store);
      addTearDown(worker.dispose);
      await worker.enqueue(3, 500, false);
      await idle(worker);
      expect(worker.operations.single.state, OperationState.conflict);
      expect(worker.current!.cents, 12000);
      expect(worker.provisionalCents, 12000);
      await worker.synchronize();
      expect(attempts, hasLength(1));
      await worker.retry(worker.operations.single, worker.current!.vector);
      await idle(worker);
      expect(worker.operations.single.state, OperationState.synchronized);
      expect(worker.current!.cents, 12500);
      expect(attempts[0]['operacaoId'], attempts[1]['operacaoId']);
      expect(attempts[1]['vetorConhecido'], [2, 0, 0]);
      // An older GET response finishing late cannot replace the confirmed balance.
      await store.save(
        scope,
        const AccountSnapshot(3, 'Ana', 12000, [2, 0, 0]),
      );
      expect((await store.account(scope, 3))!.cents, 12500);
    },
  );
}
