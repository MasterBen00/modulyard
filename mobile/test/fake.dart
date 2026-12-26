import 'dart:convert';
import 'dart:io';

import 'package:modulyard/core/api.dart';
import 'package:modulyard/core/session.dart';

/// A small server for tests: answers by "METHOD /path", and can be switched off.
class FakeServer {
  final Map<String, Object? Function(Map body)> answers = {};
  final List<({String call, Map body})> heard = [];
  bool reachable = true;

  Future<Answer> send(String method, Uri uri, Map<String, String> headers, String? body, Duration patience) async {
    if (!reachable) throw Unreachable();
    final call = '$method ${uri.path}';
    final content = body == null ? {} : jsonDecode(body) as Map;
    heard.add((call: call, body: content));
    final answer = answers[call];
    if (answer == null) return Answer(404, '{"detail":"Not here: $call"}');
    try {
      final result = answer(content);
      return Answer(200, result == null ? '' : jsonEncode(result), call == 'POST /api/auth/sign-in' ? {'modulyard_session': 'one'} : const {'XSRF-TOKEN': 'guard'});
    } on Problem catch (p) {
      return Answer(p.status, jsonEncode({'detail': p.message, 'fields': p.fields}));
    }
  }

  Iterable<Map> bodies(String call) => heard.where((h) => h.call == call).map((h) => h.body);
}

class FakeVault implements Vault {
  String? kept;
  @override
  Future<String?> read() async => kept;
  @override
  Future<void> write(String? value) async => kept = value;
}

Directory temp() => Directory.systemTemp.createTempSync('modulyard-phone');

Map me({List<String> modules = const ['platform'], bool owner = true}) => {
      'userId': 'u1', 'name': 'Robin Example', 'email': 'robin@example.test', 'companyId': 'c1', 'owner': owner, 'permissions': <String, String>{}, 'modules': modules,
      'company': {'name': 'Bright Studio', 'currencyCode': 'GBP', 'timeZone': 'Asia/Dhaka', 'numberFormat': 'standard', 'dateFormat': 'd MMM yyyy'},
      'companies': [
        {'id': 'c1', 'name': 'Bright Studio'}
      ],
    };

Map drive({String proof = 'NONE', String due = '0', List<String> barcodes = const []}) => {
      'me': {'id': 'd1', 'name': 'Robin', 'shareLocation': false}, 'today': '2027-01-15', 'company': 'Bright Studio', 'currency': 'GBP', 'locationDays': 30,
      'reasons': [
        {'id': 'r1', 'name': 'Nobody was there'}
      ],
      'purse': {'held': '10.10', 'collected': '10.10', 'handedOver': '0'}, 'cash': <Map>[],
      'routes': [
        {
          'id': 'route', 'number': 'RTE-1', 'date': '2027-01-15', 'state': 'PLANNED', 'startTime': '09:00', 'vehicle': 'Van', 'acceptedAt': null, 'startedAt': null, 'end': '2027-01-15T09:00:00Z', 'km': '12.5', 'warnings': <String>[],
          'stops': [
            for (final n in [1, 2])
              {
                'stop': {'id': 's$n', 'job': 'j$n', 'number': 'DEL-$n', 'kind': 'DELIVER', 'recipient': 'Customer $n', 'address': '$n High Street', 'position': n, 'state': 'OPEN', 'window': '', 'parcels': 1, 'weight': null, 'cashDue': n == 1 ? due : '0', 'lat': null, 'lng': null, 'near': false, 'eta': '2027-01-15T04:30:00Z', 'arrivedAt': null, 'finishedAt': null},
                'phone': null, 'goods': null, 'instructions': null, 'proof': n == 1 ? proof : 'NONE', 'codeCheck': '', 'barcodes': barcodes, 'cashCollected': '0', 'failedBecause': null,
              }
          ],
        }
      ],
    };
