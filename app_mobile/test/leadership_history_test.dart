import 'package:flutter_test/flutter_test.dart';
import 'package:iceibank_mobile/offline_store.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  test(
    'history records changes, not repeated polling or other scopes',
    () async {
      final store = await OfflineStore.open(
        factory: databaseFactoryFfiNoIsolate,
        filename: inMemoryDatabasePath,
      );
      addTearDown(store.database.close);
      await store.leadership('test', leader: 2);
      await store.leadership('test', leader: 2);
      await store.leadership('test', leader: 1);
      final result = await store.leadership('test', leader: 2);
      expect(result.map((entry) => entry.agency), [2, 1, 2]);
      expect(await store.leadership('other'), isEmpty);
    },
  );
}
