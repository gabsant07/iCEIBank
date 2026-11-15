import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'bank_api.dart';

class SessionStore {
  const SessionStore([this._storage = const FlutterSecureStorage()]);
  final FlutterSecureStorage _storage;

  String _key(BankApi api) =>
      'session:${jsonEncode(api.agencies.map((uri) => uri.toString()).toList())}';

  Future<Session?> load(BankApi api) async {
    final value = await _storage.read(key: _key(api));
    if (value == null) return null;
    final data = jsonDecode(value) as Json;
    return Session(
      data['username'] as String,
      data['agency'] as int,
      data['token'] as String,
    );
  }

  Future<void> save(BankApi api, Session session) => _storage.write(
    key: _key(api),
    value: jsonEncode({
      'username': session.username,
      'agency': session.agency,
      'token': session.token,
    }),
  );

  Future<void> clear(BankApi api) => _storage.delete(key: _key(api));
}
