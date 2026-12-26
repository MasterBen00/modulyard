import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:modulyard/core/api.dart';
import 'package:modulyard/core/store.dart';
import 'package:modulyard/delivery/driver.dart';
import 'package:modulyard/delivery/stops.dart';
import 'package:modulyard/stock/counting.dart';

import 'fake.dart';

void main() {
  late FakeServer server;
  late Ask ask;
  setUp(() {
    server = FakeServer();
    server.answers['GET /api/auth/start'] = (_) => {};
    final api = Api(send: server.send)..server = Uri.parse('http://localhost/');
    ask = (method, path, [body, patience = const Duration(seconds: 1)]) => api.call(method, path, body, patience);
  });

  group('deliveries', () {
    test('a whole route without a connection goes out later, in order and once', () async {
      final store = Store(temp());
      server.answers['GET /api/delivery/drive'] = (_) => drive(due: '5.25');
      server.answers['POST /api/delivery/drive/act'] = (_) => {'again': false, 'note': null};
      var d = Driver(ask, store);
      await d.refresh();
      server.reachable = false;
      d.act('Start', {'kind': 'START', 'routeId': 'route'});
      d.act('Arrived', {'kind': 'ARRIVE', 'stopId': 's1'});
      d.act('Deliver', {'kind': 'DONE', 'stopId': 's1', 'cash': '5.25'});
      d.act('Did not work', {'kind': 'FAILED', 'stopId': 's2', 'reasonId': 'r1'});
      await d.refresh();
      expect(d.online, false);

      // The app is closed and opened again, still without a connection.
      d = Driver(ask, store);
      expect(d.waiting, 4);
      expect(d.running!.id, 'route');
      expect(d.drive!.routes.single.stops.map((s) => s.stop.state), ['DONE', 'FAILED']);
      expect(d.drive!.routes.single.stops.last.failedBecause, 'Nobody was there');
      expect(d.drive!.purse!['held'], '15.35');

      server.reachable = true;
      await d.refresh();
      expect(server.bodies('POST /api/delivery/drive/act').map((b) => b['kind']), ['START', 'ARRIVE', 'DONE', 'FAILED']);
      expect(server.bodies('POST /api/delivery/drive/act').map((b) => b['key']).toSet().length, 4);
      expect(d.unsent, isEmpty);
      expect(store.names('wait-'), isEmpty);
    });

    test('what the office refuses is shown and stays until the driver decides', () async {
      server.answers['GET /api/delivery/drive'] = (_) => drive();
      server.answers['POST /api/delivery/drive/act'] = (b) => throw Problem('This route was given to someone else.', 409);
      final store = Store(temp());
      final d = Driver(ask, store);
      await d.refresh();
      d.act('Start', {'kind': 'START', 'routeId': 'route'});
      await d.refresh();
      expect(d.refused.single.problem, 'This route was given to someone else.');
      expect(d.running, null);
      expect(Driver(ask, store).refused.single.title, 'Start');
      d.drop(d.refused.single);
      expect(Driver(ask, store).unsent, isEmpty);
    });

    test('a server that is busy keeps everything waiting', () async {
      server.answers['GET /api/delivery/drive'] = (_) => drive();
      server.answers['POST /api/delivery/drive/act'] = (b) => throw Problem('Too much', 429);
      final d = Driver(ask, Store(temp()));
      await d.refresh();
      d.act('Start', {'kind': 'START', 'routeId': 'route'});
      await d.refresh();
      expect((d.waiting, d.refused.length), (1, 0));
    });

    test('proof and money are checked at the door', () {
      Map<String, String> check(DriveStop s, {String cash = '', String note = '', String code = '', int photos = 0, bool signature = false, int scanned = 0}) =>
          missing(s, cash: cash, note: note, code: code, photos: photos, signature: signature, scanned: scanned, money: (n) => n);
      DriveStop stop(String proof, [String due = '0', List<String> barcodes = const []]) => Drive(drive(proof: proof, due: due, barcodes: barcodes)).routes.first.stops.first;
      expect(check(stop('NONE')), isEmpty);
      expect(check(stop('NONE', '5')).keys, ['cash']);
      expect(check(stop('NONE', '5'), cash: '6').keys, ['cash']);
      expect(check(stop('NONE', '5'), cash: '4').keys, ['note']);
      expect(check(stop('NONE', '5'), cash: '4', note: 'Only had this'), isEmpty);
      expect(check(stop('PHOTO')).keys, ['photos']);
      expect(check(stop('ANY')).keys, ['proof']);
      expect(check(stop('ANY'), signature: true), isEmpty);
      expect(check(stop('BARCODE', '0', ['A', 'B']), scanned: 1).keys, ['barcodes']);
      final s = stop('CODE')..j['codeCheck'] = sha256.convert(utf8.encode('j1:1234')).toString();
      expect(check(s, code: '1234'), isEmpty);
      expect(check(s, code: '9999').keys, ['code']);
    });

    test('a place is only kept while a route runs, twice a minute', () async {
      server.answers['GET /api/delivery/drive'] = (_) => drive();
      final d = Driver(ask, Store(temp()));
      await d.refresh();
      server.reachable = false;
      final at = DateTime.utc(2027, 1, 15, 4);
      d.spot(1, 2, 10, at);
      d.act('Start', {'kind': 'START', 'routeId': 'route'});
      for (final s in [0, 10, 31]) {
        d.spot(1, 2, 10, at.add(Duration(seconds: s)));
      }
      server.reachable = true;
      server.answers['POST /api/delivery/drive/act'] = (_) => {'note': null};
      server.answers['POST /api/delivery/drive/spots'] = (_) => {'kept': 2};
      await d.refresh();
      await d.refresh();
      expect(server.bodies('POST /api/delivery/drive/spots').map((b) => (b['spots'] as List).length), [2]);
    });
  });

  group('counting', () {
    late Map record;
    Map item(String id, {String tracking = 'NONE', String quantity = '1', String? lot}) => {'kind': lot == null ? 'ITEM' : 'LOT', 'item': id, 'itemName': 'Item $id', 'quantity': quantity, 'lot': lot, 'tracking': tracking};
    setUp(() {
      record = {
        'id': 'n1', 'version': 1, 'labels': {},
        'values': {
          'state': 'COUNTING', 'number': 'CNT-1',
          'lines': [
            {'id': 'l1', 'itemId': 'a', 'itemIdLabel': 'Item a', 'locationId': 'p1', 'counted': null},
            {'id': 'l2', 'itemId': 'a', 'itemIdLabel': 'Item a', 'locationId': 'p2', 'counted': null},
            {'id': 'l3', 'itemId': 'b', 'itemIdLabel': 'Item b', 'locationId': 'p1', 'lot': 'SN1', 'counted': null},
          ],
        },
      };
      server.answers['GET /api/records/inventory.stock_count/n1'] = (_) => {'record': record};
      server.answers['GET /api/inventory/counts/n1/codes'] = (_) => [
            {'code': 'SHELF1', 'scanned': {'kind': 'PLACE', 'location': 'p1', 'locationName': 'Shelf 1'}},
            {'code': '111', 'scanned': item('a')},
            {'code': '112', 'scanned': item('a', quantity: '12')},
            {'code': '222', 'scanned': item('b', tracking: 'SERIAL')},
            {'code': 'SN1', 'scanned': item('b', tracking: 'SERIAL', lot: 'SN1')},
          ];
      server.answers['PUT /api/records/inventory.stock_count/n1'] = (b) {
        if (b['version'] != record['version']) throw Problem('Someone else changed this record.', 409);
        (record['values'] as Map)['lines'] = (b['values'] as Map)['lines'];
        record['version'] = (record['version'] as int) + 1;
        return null;
      };
    });
    Object? on(String line) => ((record['values'] as Map)['lines'] as List).cast<Map>().firstWhere((l) => l['id'] == line)['counted'];

    test('scans add up without a connection and are sent when it is back', () async {
      final store = Store(temp());
      var c = Counting('n1', ask, store);
      await c.refresh();
      server.reachable = false;
      expect(c.scan('111').text, contains('several places'));
      expect(c.scan('shelf1').text, 'You are at Shelf 1.');
      expect(c.scan('111').text, 'Item a: 1');
      expect(c.scan('112').text, 'Item a: 13');
      expect(c.scan('222').text, contains('serial number'));
      expect(c.scan('sn1').bad, false);
      expect(c.scan('SN1').text, 'SN1 was already counted.');
      expect(c.scan('nope').bad, true);
      await c.refresh();
      expect((c.online, c.unsent), (false, true));

      c = Counting('n1', ask, store);
      expect(c.counted(c.lines.first), '13');
      server.reachable = true;
      await c.refresh();
      expect((on('l1'), on('l2'), on('l3')), ('13', null, '1'));
      expect(c.unsent, false);
    });

    test('two people count the same list, and only the same line needs a decision', () async {
      final c = Counting('n1', ask, Store(temp()));
      await c.refresh();
      c.write(c.lines[0], '5');
      c.write(c.lines[2], '1');
      final lines = ((record['values'] as Map)['lines'] as List).cast<Map>();
      lines[0]['counted'] = '7';
      lines[1]['counted'] = '2';
      record['version'] = 9;
      // The phone reads its own copy, not the one of the server.
      await c.refresh();
      expect(c.clashes.single, (line: 'l1', theirs: '7', mine: '5'));
      expect((on('l1'), on('l3')), ('7', null));
      await c.settle(true);
      expect((on('l1'), on('l2'), on('l3')), ('5', '2', '1'));
    });

    test('finishing waits for a connection, and a count that someone cancelled says so', () async {
      server.answers['POST /api/records/inventory.stock_count/n1/actions/finish'] = (_) {
        (record['values'] as Map)['state'] = 'REVIEW';
        return null;
      };
      final c = Counting('n1', ask, Store(temp()));
      await c.refresh();
      server.reachable = false;
      c.write(c.lines[0], '5');
      await c.finish();
      expect((c.ready, c.counting), (true, false));
      server.reachable = true;
      await c.refresh();
      expect((on('l1'), c.ready, c.values['state']), ('5', false, 'REVIEW'));
      c.write(c.lines[0], '6');
      await expectLater(c.refresh(), throwsA(isA<Problem>()));
      expect(c.unsent, false);
    });
  });
}
