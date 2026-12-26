import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import 'api.dart';
import 'format.dart';
import 'store.dart';

/// The safe place of the phone. Only the session is kept there, never a password.
abstract class Vault {
  Future<String?> read();
  Future<void> write(String? value);
}

class PhoneVault implements Vault {
  static const _storage = FlutterSecureStorage();
  @override
  Future<String?> read() async {
    try {
      return await _storage.read(key: 'session');
    } on Exception {
      // Keys can be lost, for example when a phone was restored from a backup. Then the person signs in again.
      await _storage.deleteAll();
      return null;
    }
  }

  @override
  Future<void> write(String? value) => value == null ? _storage.delete(key: 'session') : _storage.write(key: 'session', value: value);
}

enum Phase { loading, server, signIn, code, company, ready }

/// Who uses this phone, on which server and for which company.
class Session extends ChangeNotifier {
  Session(this.api, this._vault, this._root) : _device = Store(Directory('${_root.path}/device')) {
    api.onSession = () => unawaited(_keep());
  }
  final Api api;
  final Vault _vault;
  final Directory _root;
  final Store _device;

  Phase phase = Phase.loading;
  Map? me;
  Format format = Format(const {});

  /// The server no longer knows this phone. What is on it stays, and is sent after signing in again.
  bool signedOut = false;

  bool can(String permission) => me != null && (me!['owner'] == true || (me!['permissions'] as Map).containsKey(permission));
  bool has(String module) => (me?['modules'] as List?)?.contains(module) ?? false;
  Map? get company => me?['company'] as Map?;

  /// Everybody has a place of their own, so nobody on a shared phone sees or sends the work of someone else.
  Store get store => Store(Directory('${_root.path}/${Uri.encodeComponent(api.server!.authority).replaceAll('%', '_')}/${me!['companyId']}/${me!['userId']}'));

  Future<void> open() async {
    final kept = await _vault.read();
    final server = _device.get('server');
    if (server is String) api.server = Uri.parse(server);
    if (kept != null) api.cookies.addAll((jsonDecode(kept) as Map).cast());
    final known = _device.get('me');
    if (api.server == null) return _go(Phase.server);
    if (!api.hasSession) return _go(Phase.signIn);
    if (known is Map) {
      _take(known);
      unawaited(refresh().catchError((_) {}));
    } else {
      try {
        await refresh();
      } on Exception {
        _go(Phase.signIn);
      }
    }
  }

  Future<void> _keep() => _vault.write(api.cookies.isEmpty ? null : jsonEncode(api.cookies));

  void _go(Phase next) {
    phase = next;
    notifyListeners();
  }

  void _take(Map next) {
    me = next;
    if (company != null) format = Format(company!);
    _go(next['companyId'] == null ? Phase.company : Phase.ready);
  }

  Future<void> refresh() async {
    final next = await ask('GET', '/api/auth/me') as Map;
    _device.set('me', next);
    signedOut = false;
    _take(next);
  }

  /// Every call goes through here, so the app notices when the session ended.
  Future<dynamic> ask(String method, String path, [Object? body, Duration patience = const Duration(seconds: 20)]) async {
    try {
      final answer = await api.call(method, path, body, patience);
      if (signedOut && path != '/api/auth/start') {
        signedOut = false;
        notifyListeners();
      }
      return answer;
    } on Problem catch (p) {
      if (p.status == 401 && phase == Phase.ready && !signedOut) {
        signedOut = true;
        notifyListeners();
      }
      rethrow;
    }
  }

  Future<void> useServer(String typed) async {
    final address = serverAddress(typed);
    final before = api.server;
    api.server = address;
    try {
      final answer = await api.get('/api/auth/start');
      if (answer is! Map || !answer.containsKey('signedIn')) throw const FormatException('The app was not found at this address.');
    } on Problem {
      api.server = before;
      throw const FormatException('The app was not found at this address.');
    } on Unreachable {
      api.server = before;
      throw const FormatException('Nothing answers at this address. Check it, and check your connection.');
    } on FormatException {
      api.server = before;
      rethrow;
    }
    _device.set('server', '$address');
    _go(Phase.signIn);
  }

  void otherServer() => _go(Phase.server);
  void signInAgain() => _go(Phase.signIn);

  Future<void> signIn(String email, String password) async {
    final answer = await api.post('/api/auth/sign-in', {'email': email.trim(), 'password': password}) as Map;
    if (answer['needsTwoStep'] == true) return _go(Phase.code);
    await refresh();
  }

  Future<void> sendCode(String code) async {
    await api.post('/api/auth/two-step', {'code': code.trim()});
    await refresh();
  }

  Future<void> choose(String company) async {
    await api.post('/api/companies/choose', {'companyId': company});
    await refresh();
  }

  /// Work that was not sent stays on the phone until this person signs in again. Everything else is deleted.
  Future<void> signOut() async {
    try {
      await api.post('/api/auth/sign-out').timeout(const Duration(seconds: 8));
    } on Exception {
      // The phone forgets the session either way. It can be ended from any browser under Account, Devices.
    }
    if (me?['companyId'] != null) {
      final own = store;
      for (final name in own.names('')) {
        if (!name.startsWith('wait-') && !name.startsWith('count-')) own.remove(name);
      }
    }
    api.cookies.clear();
    await _keep();
    _device.remove('me');
    me = null;
    signedOut = false;
    _go(Phase.signIn);
  }
}
