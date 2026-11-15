import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:uuid/uuid.dart';

import 'bank_api.dart';
import 'offline_store.dart';

class OfflineBanking extends ChangeNotifier {
  OfflineBanking(
    this.api,
    this.session,
    this.store, {
    this.interval = const Duration(seconds: 3),
  }) : scope = storageScope(api, session);
  final BankApi api;
  final Session session;
  final OfflineStore store;
  final Duration interval;
  final String scope;

  List<Operation> operations = const [];
  AccountSnapshot? current;
  bool offline = false;
  bool needsLogin = false;
  bool syncing = false;
  String? localError;
  Timer? _timer;
  int? _selected;
  bool _disposed = false;

  Future<void> start() async {
    operations = await store.operations(scope);
    final unresolved = operations
        .where(
          (o) =>
              o.state == OperationState.pending ||
              o.state == OperationState.conflict,
        )
        .firstOrNull;
    if (unresolved != null) _selected = unresolved.account;
    await _refresh();
    if (_disposed) return;
    _timer = Timer.periodic(interval, (_) => unawaited(synchronize()));
    unawaited(synchronize());
  }

  int get provisionalCents =>
      (current?.cents ?? 0) +
      operations
          .where(
            (entry) =>
                entry.account == current?.number &&
                entry.state == OperationState.pending,
          )
          .fold(
            0,
            (total, entry) =>
                total + (entry.withdrawal ? -entry.cents : entry.cents),
          );

  Future<void> _refresh() async {
    operations = await store.operations(scope);
    if (_selected case final number?) {
      final snapshot = await store.account(scope, number);
      if (_selected == number) current = snapshot;
    }
    if (!_disposed) notifyListeners();
  }

  Future<void> lookup(int account) async {
    api.requireOwner(session, account);
    _selected = account;
    await _refresh();
    try {
      final response = await api.balance(session, account);
      await store.save(scope, AccountSnapshot.fromJson(response));
      offline = false;
    } on BankFailure catch (error) {
      offline = error.status == 0;
      if (error.status == 401) needsLogin = true;
      if (!offline || current == null) {
        if (offline) {
          throw const BankFailure(
            0,
            'Consulte esta conta online antes de registrar operações offline.',
          );
        }
        rethrow;
      }
    } finally {
      await _refresh();
    }
  }

  Future<void> enqueue(int account, int cents, bool withdrawal) async {
    api.requireOwner(session, account);
    _selected = account;
    await _refresh();
    if (current == null) await lookup(account);
    final snapshot = current;
    if (snapshot == null) {
      throw const BankFailure(
        0,
        'Consulte esta conta online antes de registrar operações offline.',
      );
    }
    if (withdrawal && provisionalCents < cents) {
      throw const BankFailure(422, 'Saldo provisório insuficiente.');
    }
    await store.enqueue(
      scope,
      Operation(const Uuid().v4(), account, cents, withdrawal, snapshot.vector),
    );
    await _refresh();
    unawaited(synchronize());
  }

  Future<void> retry(Operation operation, List<int> confirmedVector) async {
    await store.retry(scope, operation, confirmedVector);
    await _refresh();
    unawaited(synchronize());
  }

  Future<void> discard(Operation operation) async {
    await store.discard(scope, operation);
    await _refresh();
    unawaited(synchronize());
  }

  Future<void> synchronize() async {
    if (_disposed || syncing || needsLogin) return;
    syncing = true;
    localError = null;
    try {
      final blockedAccounts = <int>{};
      final entries = await store.operations(scope);
      for (final operation in entries) {
        if (_disposed) break;
        if (operation.state == OperationState.conflict) {
          blockedAccounts.add(operation.account);
        }
        if (operation.state != OperationState.pending ||
            blockedAccounts.contains(operation.account)) {
          continue;
        }
        try {
          final result = await api.sync(
            session,
            operation.account,
            operation.cents,
            operation.withdrawal,
            operation.id,
            operation.vector,
          );
          await store.resolve(
            scope,
            operation,
            OperationState.synchronized,
            snapshot: AccountSnapshot.fromJson(result),
          );
          offline = false;
        } on BankFailure catch (error) {
          if (error.status == 401) {
            needsLogin = true;
            break;
          }
          if (error.status == 0 ||
              error.status == 408 ||
              error.status == 429 ||
              error.status >= 500) {
            offline = error.status == 0;
            break; // Same operation ID is retried; a lost response can hide a commit.
          }
          final account = error.body['contaAtual'];
          final vector = error.body['vetorAtual'];
          if (error.status == 409 && account is Json && vector is List) {
            await store.resolve(
              scope,
              operation,
              OperationState.conflict,
              snapshot: AccountSnapshot.fromJson({
                ...account,
                'vetorAtual': vector,
              }),
              message: error.message,
            );
            blockedAccounts.add(operation.account);
          } else {
            await store.resolve(
              scope,
              operation,
              OperationState.rejected,
              message: error.message,
            );
          }
          offline = false;
        }
      }
    } catch (_) {
      localError =
          'Não foi possível confirmar a operação. Ela permanece na fila para nova tentativa.';
    } finally {
      if (!_disposed) {
        try {
          await _refresh();
        } catch (_) {
          localError = 'Não foi possível ler a fila de operações.';
          if (!_disposed) notifyListeners();
        }
      }
      syncing = false;
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _timer?.cancel();
    super.dispose();
  }
}
