/// Use a Modulyard app from your own program.
///
/// Whoever has your program can read an API key inside it. So in an app for many people, let your own server hold the key,
/// or give each person a key of their own.
library;

import 'dart:convert';

import 'package:http/http.dart' as http;

/// The server said no, in words that can be shown.
class Problem implements Exception {
  Problem(this.message, this.status, [this.fields = const {}]);
  final String message;
  final int status;

  /// Field name to what is wrong with it.
  final Map<String, String> fields;
  @override
  String toString() => message;
}

class Row {
  Row.from(Map<String, dynamic> json)
    : id = json['id'] as String,
      version = json['version'] as int,
      archived = json['archived'] as bool? ?? false,
      values = json['values'] as Map<String, dynamic>? ?? const {},
      labels = (json['labels'] as Map<String, dynamic>? ?? const {}).map((k, v) => MapEntry(k, '$v'));
  final String id;
  final int version;
  final bool archived;
  final Map<String, dynamic> values;

  /// The names of linked records.
  final Map<String, String> labels;
}

class Filter {
  const Filter(this.field, this.operator, [this.value]);
  final String field;

  /// is, not, contains, more, less, at_least, at_most, empty, filled or one_of
  final String operator;
  final Object? value;
  Map<String, Object?> toJson() => {'field': field, 'operator': operator, 'value': value};
}

class Modulyard {
  Modulyard(this.server, this._key, {http.Client? client}) : _client = client ?? http.Client();
  final Uri server;
  final String _key;
  final http.Client _client;

  Records records(String type) => Records._(this, type);
  void close() => _client.close();

  /// Any address, such as one of your own module.
  Future<dynamic> call(String method, String path, [Object? body]) async {
    final answer = await _send(() => http.Request(method, server.resolve(path))
      ..headers.addAll({if (body != null) 'Content-Type': 'application/json'})
      ..body = body == null ? '' : jsonEncode(body));
    return answer.body.isEmpty ? null : jsonDecode(utf8.decode(answer.bodyBytes));
  }

  Future<List<int>> file(String id) async => (await _send(() => http.Request('GET', server.resolve('/api/files/$id')))).bodyBytes;

  Future<http.Response> _send(http.BaseRequest Function() make) async {
    for (var attempt = 1; ; attempt++) {
      final request = make()..headers.addAll({'Accept': 'application/json', 'Authorization': 'Bearer $_key'});
      final answer = await http.Response.fromStream(await _client.send(request).timeout(const Duration(seconds: 30)));
      if (answer.statusCode < 300) return answer;
      // Nothing was done yet when the server asks to slow down, so the same can be sent again.
      if (answer.statusCode == 429 && attempt < 4) {
        await Future<void>.delayed(Duration(seconds: (int.tryParse(answer.headers['retry-after'] ?? '') ?? 1 << attempt).clamp(0, 60)));
        continue;
      }
      Object? said;
      try {
        said = jsonDecode(utf8.decode(answer.bodyBytes));
      } on FormatException {
        said = null;
      }
      final map = said is Map ? said : const {};
      throw Problem(map['detail'] as String? ?? 'The server answered ${answer.statusCode}.', answer.statusCode, {
        for (final f in (map['fields'] as Map? ?? {}).entries) '${f.key}': '${f.value}',
      });
    }
  }
}

class Records {
  Records._(this._app, this.type);
  final Modulyard _app;
  final String type;
  String get _at => '/api/records/$type';

  Future<({List<Row> rows, int total})> find({String? search, List<Filter> filters = const [], String? sort, bool archived = false, int page = 0, int size = 50}) async {
    final found = await _app.call('POST', '$_at/find', {'search': search, 'filters': filters, 'sort': sort, 'archived': archived, 'page': page, 'size': size});
    return (rows: [for (final r in found['rows'] as List) Row.from(r as Map<String, dynamic>)], total: found['total'] as int);
  }

  /// Every one, page by page.
  Stream<Row> all({String? search, List<Filter> filters = const [], String? sort}) async* {
    for (var page = 0, seen = 0; ; page++) {
      final found = await find(search: search, filters: filters, sort: sort, page: page, size: 200);
      yield* Stream.fromIterable(found.rows);
      seen += found.rows.length;
      if (found.rows.isEmpty || seen >= found.total) return;
    }
  }

  Future<Row> get(String id) async => Row.from((await _app.call('GET', '$_at/$id'))['record'] as Map<String, dynamic>);

  /// Gives the new id.
  Future<String> add(Map<String, Object?> values) async => (await _app.call('POST', _at, values))['id'] as String;

  /// Refused when somebody changed the record after the version you give.
  Future<void> change(String id, int version, Map<String, Object?> values) => _app.call('PUT', '$_at/$id', {'version': version, 'values': values});
  Future<void> act(String id, String action) => _app.call('POST', '$_at/$id/actions/$action');
  Future<void> archive(String id) => _app.call('POST', '$_at/$id/archive');

  /// Gives the id of the file.
  Future<String> attach(String id, String name, List<int> content) async {
    final answer = await _app._send(() => http.MultipartRequest('POST', _app.server.resolve('/api/files/of/$type/$id'))..files.add(http.MultipartFile.fromBytes('file', content, filename: name)));
    return jsonDecode(answer.body)['id'] as String;
  }
}
