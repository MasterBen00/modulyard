import 'dart:async';
import 'dart:convert';
import 'dart:io';

/// The server said no, in words that can be shown.
class Problem implements Exception {
  Problem(this.message, this.status, [this.fields = const {}]);
  final String message;
  final int status;
  final Map<String, String> fields;

  /// Trying the same again later can still work.
  bool get later => status == 401 || status == 403 || status == 429 || status >= 500;
  @override
  String toString() => fields.values.firstOrNull ?? message;
}

/// There was no answer, or one that does not come from Modulyard, such as the sign-in page of a hotel network.
class Unreachable implements Exception {
  @override
  String toString() => 'There is no connection to the server.';
}

class Answer {
  Answer(this.status, this.body, [this.cookies = const {}]);
  final int status;
  final String body;
  final Map<String, String> cookies;
}

typedef Send = Future<Answer> Function(String method, Uri uri, Map<String, String> headers, String? body, Duration patience);

/// Talks to one server with the same session cookie and the same protection as a browser.
class Api {
  Api({Send? send}) : _send = send ?? _overTheNetwork;
  static const _session = 'modulyard_session', _guard = 'XSRF-TOKEN';
  final Send _send;
  Uri? server;
  final Map<String, String> cookies = {};
  bool get hasSession => cookies.containsKey(_session);

  /// Told when the server starts or ends the session.
  void Function()? onSession;

  Future<dynamic> get(String path) => call('GET', path);
  Future<dynamic> post(String path, [Object? body]) => call('POST', path, body);
  Future<dynamic> put(String path, Object? body) => call('PUT', path, body);

  Future<dynamic> call(String method, String path, [Object? body, Duration patience = const Duration(seconds: 20)]) async {
    if (method != 'GET' && !cookies.containsKey(_guard)) await call('GET', '/api/auth/start');
    final answer = await _send(method, server!.resolve(path), {
      'Accept': 'application/json',
      if (cookies.isNotEmpty) 'Cookie': cookies.entries.map((c) => '${c.key}=${c.value}').join('; '),
      if (method != 'GET') 'X-XSRF-TOKEN': ?cookies[_guard],
      if (body != null) 'Content-Type': 'application/json',
    }, body == null ? null : jsonEncode(body), patience);
    final before = cookies[_session];
    answer.cookies.forEach((name, value) => value.isEmpty ? cookies.remove(name) : cookies[name] = value);
    if (cookies[_session] != before) onSession?.call();
    final Object? content;
    try {
      content = answer.body.isEmpty ? null : jsonDecode(answer.body);
    } on FormatException {
      throw answer.status >= 400 ? Problem('Something went wrong. Try again.', answer.status) : Unreachable();
    }
    if (answer.status >= 300 && answer.status < 400) throw Unreachable();
    if (answer.status >= 400) {
      final said = content is Map ? content : const {};
      if (answer.status == 502 || answer.status == 503 || answer.status == 504) throw Unreachable();
      throw Problem(said['detail'] as String? ?? (answer.status == 401 ? 'Sign in again.' : 'Something went wrong. Try again.'), answer.status,
          {for (final f in (said['fields'] as Map? ?? {}).entries) '${f.key}': '${f.value}'});
    }
    return content;
  }
}

final _client = HttpClient()..connectionTimeout = const Duration(seconds: 10);

Future<Answer> _overTheNetwork(String method, Uri uri, Map<String, String> headers, String? body, Duration patience) async {
  try {
    return await () async {
      final request = await _client.openUrl(method, uri);
      // Following a redirect could hand the session to another address.
      request.followRedirects = false;
      request.headers.set(HttpHeaders.userAgentHeader, 'ModulyardApp (${Platform.isIOS ? 'iPhone' : 'Android'})');
      headers.forEach(request.headers.set);
      if (body != null) {
        final bytes = utf8.encode(body);
        request.contentLength = bytes.length;
        request.add(bytes);
      }
      final response = await request.close();
      return Answer(response.statusCode, await response.transform(utf8.decoder).join(), {for (final c in response.cookies) c.name: c.maxAge == 0 ? '' : c.value});
    }()
        .timeout(patience);
  } on IOException {
    throw Unreachable();
  } on TimeoutException {
    throw Unreachable();
  } on FormatException {
    throw Unreachable();
  }
}

/// "shop.example.com" becomes an address. Unprotected addresses are only allowed inside the own network.
/// Throws a [FormatException] with a sentence for the person.
Uri serverAddress(String typed) {
  var text = typed.trim();
  if (text.isEmpty) throw const FormatException('Enter an address.');
  final bare = !text.contains('://');
  if (bare) text = 'https://$text';
  final uri = Uri.tryParse(text);
  if (uri == null || uri.host.isEmpty || !{'http', 'https'}.contains(uri.scheme) || uri.userInfo.isNotEmpty) throw const FormatException('This is not an address. It looks like app.example.com.');
  final near = _near(uri.host);
  final scheme = bare && near ? 'http' : uri.scheme;
  if (scheme == 'http' && !near) throw const FormatException('Use an address that starts with https, so nobody can read along.');
  return Uri(scheme: scheme, host: uri.host, port: uri.hasPort ? uri.port : null, path: '/');
}

bool _near(String host) {
  if (host == 'localhost' || host.endsWith('.local') || host.endsWith('.localhost')) return true;
  final ip = InternetAddress.tryParse(host);
  if (ip == null) return false;
  if (ip.isLoopback) return true;
  final [a, b, ...] = ip.rawAddress;
  return ip.type == InternetAddressType.IPv4 ? a == 10 || (a == 172 && b >= 16 && b < 32) || (a == 192 && b == 168) : (a & 0xfe) == 0xfc;
}
