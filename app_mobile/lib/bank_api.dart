import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;

typedef Json = Map<String, dynamic>;

final class Session {
  const Session(this.username, this.agency, this.token);
  final String username;
  final int agency;
  final String token;
}

final class BankFailure implements Exception {
  const BankFailure(this.status, this.message, [this.body = const {}]);
  final int status;
  final String message;
  final Json body;
}

class BankApi {
  BankApi(
    this._client,
    this.agencies, {
    this.timeout = const Duration(seconds: 3),
  });
  final http.Client _client;
  final List<Uri> agencies;
  final Duration timeout;

  factory BankApi.configured() => BankApi(http.Client(), [
    Uri.parse(
      const String.fromEnvironment(
        'AGENCY_0_URL',
        defaultValue: 'http://10.0.2.2:8581',
      ),
    ),
    Uri.parse(
      const String.fromEnvironment(
        'AGENCY_1_URL',
        defaultValue: 'http://10.0.2.2:8582',
      ),
    ),
    Uri.parse(
      const String.fromEnvironment(
        'AGENCY_2_URL',
        defaultValue: 'http://10.0.2.2:8583',
      ),
    ),
  ]);

  int owner(int account) => account % agencies.length;

  void requireOwner(Session session, int account) {
    final agency = owner(account);
    if (session.agency != agency) {
      throw BankFailure(
        400,
        'A conta pertence à agência $agency. Entre nessa agência para movimentá-la.',
      );
    }
  }

  Future<Session> login(int agency, String username, String password) async {
    final data = await _request(
      agency,
      '/api/auth/login',
      body: {'username': username, 'password': password},
    );
    return Session(username, data['agencyId'] as int, data['token'] as String);
  }

  Future<Json> balance(Session session, int account) {
    requireOwner(session, account);
    return _request(
      session.agency,
      '/api/accounts/$account',
      token: session.token,
    );
  }

  Future<Json> sync(
    Session session,
    int account,
    int cents,
    bool withdrawal,
    String operationId,
    List<int> vector,
  ) {
    requireOwner(session, account);
    return _request(
      session.agency,
      '/api/accounts/$account/sincronizar',
      token: session.token,
      body: {
        'operacaoId': operationId,
        'tipo': withdrawal ? 'SAQUE' : 'DEPOSITO',
        'valor': cents / 100,
        'vetorConhecido': vector,
      },
    );
  }

  Future<Json> transfer(Session session, int from, int to, int cents) {
    requireOwner(session, from);
    return _request(
      session.agency,
      '/api/transfers',
      token: session.token,
      body: {
        'sourceAccount': from,
        'destinationAccount': to,
        'amount': cents / 100,
      },
    );
  }

  Future<int?> leader(int preferred) async {
    var reached = false;
    for (var offset = 0; offset < agencies.length; offset++) {
      final agency = (preferred + offset) % agencies.length;
      try {
        final data = await _request(agency, '/bully/lider');
        reached = true;
        final leader = data['liderAtual'];
        if (leader is int && leader >= 0 && leader < agencies.length) {
          return leader;
        }
      } on BankFailure {
        // If a node is unavailable, ask another without sending a bank token.
      }
    }
    if (reached) return null;
    throw const BankFailure(0, 'Nenhuma agência respondeu.');
  }

  Future<Json> _request(
    int agency,
    String path, {
    String? token,
    Json? body,
  }) async {
    final url = agencies[agency].resolve(path);
    final headers = {
      'Accept': 'application/json',
      if (token != null) 'Authorization': 'Bearer $token',
    };
    final http.Response response;
    try {
      response =
          await (body == null
                  ? _client.get(url, headers: headers)
                  : _client.post(
                      url,
                      headers: {...headers, 'Content-Type': 'application/json'},
                      body: jsonEncode(body),
                    ))
              .timeout(path == '/api/transfers' ? const Duration(seconds: 20) : timeout);
    } on TimeoutException {
      throw const BankFailure(0, 'A agência não respondeu a tempo.');
    } on http.ClientException {
      throw const BankFailure(0, 'Não foi possível conectar à agência.');
    }
    Json data = const {};
    try {
      final decoded = jsonDecode(utf8.decode(response.bodyBytes));
      if (decoded is Json) data = decoded;
    } on FormatException {
      // The HTTP status still matters if intermediaries return HTML.
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw BankFailure(
        response.statusCode,
        response.statusCode == 401
            ? 'Acesso negado ou sessão vencida. Entre novamente.'
            : data['message']?.toString() ??
                  'Erro HTTP ${response.statusCode}.',
        data,
      );
    }
    if (data.isEmpty) {
      throw const BankFailure(502, 'Resposta inválida da agência.');
    }
    return data;
  }

  void close() => _client.close();
}

int parseCents(String value) {
  final match = RegExp(
    r'^([0-9]{1,10})(?:[,.]([0-9]{1,2}))?$',
  ).firstMatch(value.trim());
  if (match == null) {
    throw const FormatException('Digite um valor com até duas casas decimais.');
  }
  final cents =
      int.parse(match[1]!) * 100 + int.parse((match[2] ?? '').padRight(2, '0'));
  if (cents == 0) {
    throw const FormatException('O valor deve ser maior que zero.');
  }
  return cents;
}

String money(int cents) {
  final absolute = cents.abs();
  return '${cents < 0 ? "-" : ""}R\$ ${absolute ~/ 100},${(absolute % 100).toString().padLeft(2, "0")}';
}
