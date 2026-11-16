import 'dart:convert';

import 'package:path/path.dart' as path;
import 'package:sqflite/sqflite.dart';

import 'bank_api.dart';

enum OperationState { pending, synchronized, conflict, rejected }

final class AccountSnapshot {
  const AccountSnapshot(this.number, this.name, this.cents, this.vector);
  final int number;
  final String name;
  final int cents;
  final List<int> vector;

  factory AccountSnapshot.fromJson(Json json) => AccountSnapshot(
    json['accountNumber'] as int,
    json['holderName'] as String,
    ((json['balance'] as num) * 100).round(),
    List<int>.unmodifiable((json['vetorAtual'] as List).cast<int>()),
  );

  factory AccountSnapshot.fromRow(Json row) => AccountSnapshot(
    row['account'] as int,
    row['holder'] as String,
    row['cents'] as int,
    (jsonDecode(row['vector'] as String) as List).cast<int>(),
  );
}

final class Operation {
  const Operation(
    this.id,
    this.account,
    this.cents,
    this.withdrawal,
    this.vector, {
    this.state = OperationState.pending,
    this.message,
  });
  final String id;
  final int account;
  final int cents;
  final bool withdrawal;
  final List<int> vector;
  final OperationState state;
  final String? message;

  static Operation fromRow(Json row) => Operation(
    row['id'] as String,
    row['account'] as int,
    row['cents'] as int,
    row['withdrawal'] == 1,
    (jsonDecode(row['vector'] as String) as List).cast<int>(),
    state: OperationState.values.byName(row['status'] as String),
    message: row['message'] as String?,
  );
}

String storageScope(BankApi api, Session session) => jsonEncode([
  api.agencies[session.agency].toString(),
  session.agency,
  session.username,
]);

typedef LeaderObservation = ({int agency, DateTime observedAt});

class OfflineStore {
  const OfflineStore(this.database);
  final Database database;

  static Future<OfflineStore> open({
    DatabaseFactory? factory,
    String? filename,
  }) async {
    final dbFactory = factory ?? databaseFactory;
    final db = await dbFactory.openDatabase(
      filename ?? path.join(await dbFactory.getDatabasesPath(), 'iceibank.db'),
      options: OpenDatabaseOptions(
        version: 2,
        onUpgrade: (db, oldVersion, _) async {
          if (oldVersion < 2) await _createLeadershipTable(db);
        },
        onCreate: (db, _) async {
          await db.execute(
            '''CREATE TABLE accounts (
          scope TEXT NOT NULL, account INTEGER NOT NULL, holder TEXT NOT NULL,
          cents INTEGER NOT NULL, vector TEXT NOT NULL, PRIMARY KEY(scope, account))''',
          );
          await db.execute('''CREATE TABLE operations (
          seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL UNIQUE, scope TEXT NOT NULL,
          account INTEGER NOT NULL, cents INTEGER NOT NULL, withdrawal INTEGER NOT NULL,
          vector TEXT NOT NULL, status TEXT NOT NULL, message TEXT)''');
          await db.execute('CREATE INDEX ops_scope ON operations(scope, seq)');
          await _createLeadershipTable(db);
        },
      ),
    );
    return OfflineStore(db);
  }

  static Future<void> _createLeadershipTable(DatabaseExecutor db) => db.execute(
    'CREATE TABLE leadership (seq INTEGER PRIMARY KEY, scope TEXT NOT NULL, agency INTEGER NOT NULL, observed INTEGER NOT NULL)',
  );

  Future<List<LeaderObservation>> leadership(
    String scope, {
    int? leader,
  }) => database.transaction((db) async {
    const limit = 8;
    var rows = await db.query(
      'leadership',
      where: 'scope = ?',
      whereArgs: [scope],
      orderBy: 'seq DESC',
      limit: limit,
    );
    if (leader != null && (rows.isEmpty || rows.first['agency'] != leader)) {
      await db.insert('leadership', {
        'scope': scope,
        'agency': leader,
        'observed': DateTime.now().millisecondsSinceEpoch,
      });
      await db.rawDelete(
        'DELETE FROM leadership WHERE scope = ? AND seq NOT IN (SELECT seq FROM leadership WHERE scope = ? ORDER BY seq DESC LIMIT ?)',
        [scope, scope, limit],
      );
      rows = await db.query(
        'leadership',
        where: 'scope = ?',
        whereArgs: [scope],
        orderBy: 'seq DESC',
        limit: limit,
      );
    }
    return [
      for (final row in rows)
        (
          agency: row['agency'] as int,
          observedAt: DateTime.fromMillisecondsSinceEpoch(
            row['observed'] as int,
          ),
        ),
    ];
  });

  Future<void> save(String scope, AccountSnapshot account) =>
      database.transaction((txn) => _save(txn, scope, account));

  Future<void> _save(
    DatabaseExecutor db,
    String scope,
    AccountSnapshot account,
  ) async {
    final old = await _account(db, scope, account.number);
    if (old != null &&
        old.vector.length == account.vector.length &&
        List.generate(
          old.vector.length,
          (i) => old.vector[i] > account.vector[i],
        ).any((above) => above)) {
      // A delayed network response must not replace an already newer snapshot.
      return;
    }
    await db.insert('accounts', {
      'scope': scope,
      'account': account.number,
      'holder': account.name,
      'cents': account.cents,
      'vector': jsonEncode(account.vector),
    }, conflictAlgorithm: ConflictAlgorithm.replace);
  }

  Future<AccountSnapshot?> account(String scope, int number) =>
      _account(database, scope, number);

  Future<AccountSnapshot?> _account(
    DatabaseExecutor db,
    String scope,
    int number,
  ) async {
    final rows = await db.query(
      'accounts',
      where: 'scope = ? AND account = ?',
      whereArgs: [scope, number],
    );
    return rows.isEmpty ? null : AccountSnapshot.fromRow(rows.single);
  }

  Future<List<Operation>> operations(String scope) async =>
      (await database.query(
        'operations',
        where: 'scope = ?',
        whereArgs: [scope],
        orderBy: 'seq',
      )).map(Operation.fromRow).toList(growable: false);

  Future<void> enqueue(String scope, Operation operation) async {
    await database.insert('operations', {
      'scope': scope,
      'id': operation.id,
      'account': operation.account,
      'cents': operation.cents,
      'withdrawal': operation.withdrawal ? 1 : 0,
      'vector': jsonEncode(operation.vector),
      'status': operation.state.name,
    });
  }

  Future<void> resolve(
    String scope,
    Operation operation,
    OperationState state, {
    AccountSnapshot? snapshot,
    String? message,
  }) => database.transaction((txn) async {
    if (snapshot != null) await _save(txn, scope, snapshot);
    await txn.update(
      'operations',
      {'status': state.name, 'message': message},
      where: 'scope = ? AND id = ? AND status = ?',
      whereArgs: [scope, operation.id, OperationState.pending.name],
    );
  });

  Future<void> retry(
    String scope,
    Operation operation,
    List<int> confirmedVector,
  ) => database.transaction((txn) async {
    await txn.update(
      'operations',
      {
        'status': OperationState.pending.name,
        'vector': jsonEncode(confirmedVector),
        'message': null,
      },
      where: 'scope = ? AND id = ? AND status = ?',
      whereArgs: [scope, operation.id, OperationState.conflict.name],
    );
  });

  Future<void> discard(String scope, Operation operation) async {
    await database.delete(
      'operations',
      where: 'scope = ? AND id = ? AND status = ?',
      whereArgs: [scope, operation.id, OperationState.conflict.name],
    );
  }
}
