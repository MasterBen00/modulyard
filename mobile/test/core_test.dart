import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:modulyard/core/api.dart';
import 'package:modulyard/core/format.dart';
import 'package:modulyard/core/session.dart';
import 'package:modulyard/core/store.dart';

import 'fake.dart';

void main() {
  test('only the own network may be used without protection', () {
    expect('${serverAddress(' app.example.com ')}', 'https://app.example.com/');
    expect('${serverAddress('192.168.1.5:8088')}', 'http://192.168.1.5:8088/');
    expect('${serverAddress('localhost:8088')}', 'http://localhost:8088/');
    expect('${serverAddress('https://app.example.com/somewhere?x=1')}', 'https://app.example.com/');
    for (final wrong in ['', 'http://app.example.com', 'http://8.8.8.8', 'http://172.32.0.1', 'ftp://10.0.0.1', 'https://me:pw@app.example.com']) {
      expect(() => serverAddress(wrong), throwsFormatException, reason: wrong);
    }
  });

  test('numbers stay exact and look as the company wants', () {
    final f = Format({'numberFormat': 'standard', 'currencyCode': 'BDT', 'timeZone': 'Asia/Dhaka', 'dateFormat': 'dd/MM/yyyy'});
    expect(f.number('1234567.5000'), '1,234,567.5');
    expect(f.number('12345678901234567890.123456'), '12,345,678,901,234,567,890.123456');
    expect(f.money('1234.995'), '1,235.00');
    expect(f.money('-0.001'), '0.00');
    expect(f.money('5', 'JPY'), 'JPY 5');
    expect(Format({'numberFormat': 'south_asian'}).number('123456789'), '12,34,56,789');
    expect(f.moment('2027-01-15T20:30:00Z'), '16/01/2027, 02:30');
    expect(plus('0.1', '0.20'), '0.30');
    expect(plus('-1.5', '1'), '-0.5');
    expect(typedNumber('1,250.50'), '1250.50');
    expect(typedNumber('12.5.1'), null);
  });

  test('a file is never half written, and names cannot leave the folder', () {
    final store = Store(temp());
    store.set('wait-2', {'a': 1});
    store.set('wait-1', {'a': 2});
    expect(store.names('wait-'), ['wait-1', 'wait-2']);
    expect(store.get('nothing'), null);
    expect(() => store.set('../me', 1), throwsArgumentError);
    expect(newKey(), matches(RegExp(r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$')));
  });

  test('a person stays signed in, works offline, and is asked again when the session ended', () async {
    final server = FakeServer(), vault = FakeVault(), folder = temp();
    server.answers['GET /api/auth/start'] = (_) => {'signedIn': false};
    server.answers['POST /api/auth/sign-in'] = (_) => {'needsTwoStep': false};
    server.answers['GET /api/auth/me'] = (_) => me();
    final first = Session(Api(send: server.send), vault, folder);
    await first.open();
    expect(first.phase, Phase.server);
    await first.useServer('localhost:8088');
    expect(first.phase, Phase.signIn);
    await first.signIn('robin@example.test', 'secret');
    expect(first.phase, Phase.ready);
    expect(jsonDecode(vault.kept!)['modulyard_session'], 'one');
    expect(vault.kept, isNot(contains('secret')));

    server.reachable = false;
    final second = Session(Api(send: server.send), vault, folder);
    await second.open();
    expect(second.phase, Phase.ready);
    expect(second.format.currency, 'GBP');
    second.store.set('drive', {'x': 1});
    second.store.set('wait-1', {'x': 1});

    server.reachable = true;
    server.answers['GET /api/my-approvals'] = (_) => throw Problem('Sign in.', 401);
    await expectLater(second.ask('GET', '/api/my-approvals'), throwsA(isA<Problem>()));
    expect(second.signedOut, true);
    expect(second.phase, Phase.ready);

    final own = second.store;
    await second.signOut();
    expect(vault.kept, null);
    expect(own.get('drive'), null);
    expect(own.get('wait-1'), isNotNull);
  });

  test('a page of a hotel network is not an answer', () async {
    final api = Api(send: (_, _, _, _, _) async => Answer(200, '<html>Welcome</html>'))..server = Uri.parse('https://app.example.com/');
    await expectLater(api.get('/api/auth/me'), throwsA(isA<Unreachable>()));
    final moved = Api(send: (_, _, _, _, _) async => Answer(302, ''))..server = Uri.parse('https://app.example.com/');
    await expectLater(moved.get('/api/auth/me'), throwsA(isA<Unreachable>()));
  });
}
