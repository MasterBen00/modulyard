import 'dart:convert';

import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:modulyard_client/modulyard_client.dart';
import 'package:test/test.dart';

void main() {
  final seen = <http.Request>[];
  var busy = 0;
  final app = Modulyard(Uri.parse('http://app.test'), 'mk_test', client: MockClient((request) async {
    seen.add(request);
    http.Response say(int status, Object? body) => http.Response(body == null ? '' : jsonEncode(body), status, headers: {'content-type': 'application/json; charset=utf-8', 'retry-after': '0'});
    if (busy-- > 0) return say(429, {});
    if (request.url.path.endsWith('/find')) {
      final page = jsonDecode(request.body)['page'] as int;
      return say(200, {'total': 201, 'rows': [for (var i = 0; i < (page == 0 ? 200 : 1); i++) {'id': '$page-$i', 'version': 1, 'values': {}}]});
    }
    if (request.url.path.endsWith('/bad')) return say(422, {'detail': 'Look at the marked fields.', 'fields': {'name': 'Give it a name.'}});
    if (request.method == 'PUT') return say(200, null);
    return say(200, request.method == 'POST' ? {'id': 'new'} : {'record': {'id': 'one', 'version': 3, 'values': {'name': 'Zoë'}}});
  }));

  test('reads, adds and changes records with the key', () async {
    final contacts = app.records('contacts.contact');
    final one = await contacts.get('one');
    expect((one.version, one.values['name']), (3, 'Zoë'));
    expect(await contacts.add({'name': 'Ada'}), 'new');
    await contacts.change('one', 3, {'name': 'Ada L'});
    expect(seen.last.headers['Authorization'], 'Bearer mk_test');
    expect(jsonDecode(seen.last.body), {'version': 3, 'values': {'name': 'Ada L'}});
    expect(await contacts.all(filters: [const Filter('name', 'contains', 'a')]).length, 201);
    expect(await contacts.attach('one', 'a.txt', utf8.encode('hello')), 'new');
  });

  test('waits when asked to, and says what is wrong', () async {
    busy = 2;
    expect((await app.records('x').get('one')).id, 'one');
    await expectLater(app.call('GET', '/api/m/shop/bad'), throwsA(isA<Problem>().having((p) => p.fields['name'], 'name', 'Give it a name.')));
  });
}
