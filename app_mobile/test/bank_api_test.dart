import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:iceibank_mobile/bank_api.dart';

void main() {
  final agencies = List.generate(
    3,
    (id) => Uri.parse('http://localhost:${8080 + id}'),
  );

  test('liderança tenta outro nó sem enviar JWT', () async {
    final ports = <int>[];
    final api = BankApi(
      MockClient((request) async {
        ports.add(request.url.port);
        expect(request.url.path, '/bully/lider');
        expect(request.headers.containsKey('Authorization'), isFalse);
        if (request.url.port == 8080) throw http.ClientException('offline');
        return http.Response('{"idAgencia":1,"liderAtual":2}', 200);
      }),
      agencies,
    );
    expect(await api.leader(0), 2);
    expect(ports, [8080, 8081]);
  });

  test(
    'transferência usa o dono da origem e preserva status assíncrono',
    () async {
      final api = BankApi(
        MockClient((request) async {
          expect(request.url.port, 8080);
          expect(request.url.path, '/api/transfers');
          expect(request.headers['Authorization'], 'Bearer teste');
          expect(
            request.body,
            '{"sourceAccount":3,"destinationAccount":4,"amount":2.25}',
          );
          return http.Response('{"status":"PUBLISHED"}', 200);
        }),
        agencies,
      );
      const session = Session('admin', 0, 'teste');
      expect((await api.transfer(session, 3, 4, 225))['status'], 'PUBLISHED');
      expect(
        () => api.transfer(session, 4, 3, 225),
        throwsA(isA<BankFailure>()),
      );
    },
  );

  test('valor exige centavos exatos e positivos', () {
    expect(parseCents('23,05'), 2305);
    expect(parseCents('2.1'), 210);
    expect(() => parseCents('1.005'), throwsFormatException);
    expect(() => parseCents('0'), throwsFormatException);
  });
}
