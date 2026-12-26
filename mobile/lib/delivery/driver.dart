import 'dart:async';

import 'package:flutter/foundation.dart';

import '../core/api.dart';
import '../core/session.dart';
import '../core/store.dart';
import 'stops.dart';

/// Something the driver did that the server does not know yet. A problem means the server said no.
class Unsent {
  Unsent(this.name, this.title, this.act, [this.problem]);
  final String name, title;
  final Map act;
  String? problem;
}

typedef Ask = Future<dynamic> Function(String method, String path, [Object? body, Duration patience]);

/// The phone of a driver. Everything here survives a closed app and a lost connection.
class Driver extends ChangeNotifier {
  Driver(this._ask, this._store) {
    if (_store.get('drive') case final Map known) _known = Drive(known);
    knownAt = _store.get('drive-at') as String?;
    mapApp = _store.get('drive-map') as String? ?? '';
    if (_store.get('drive-spots') case final Map kept) _spots = kept;
    for (final name in _store.names('wait-')) {
      if (_store.get(name) case final Map e) unsent.add(Unsent(name, e['title'] as String, e['act'] as Map, e['problem'] as String?));
    }
  }
  factory Driver.of(Session session) => Driver(session.ask, session.store);
  final Ask _ask;
  final Store _store;

  Drive? _known;
  String? knownAt;
  String mapApp = '';
  final List<Unsent> unsent = [];
  bool online = true;
  String loadProblem = '';

  /// Told what the office has to say about a step, and about a step it refused.
  void Function(String text, bool bad)? say;

  /// What was refused is not shown as done. The driver has to look at it.
  Drive? get drive => _known == null ? null : overlay(_known!, unsent.where((u) => u.problem == null).map((u) => u.act));
  List<Unsent> get refused => unsent.where((u) => u.problem != null).toList();
  int get waiting => unsent.length - refused.length;
  DriveRoute? get running => drive?.routes.where((r) => r.state == 'RUNNING').firstOrNull;

  bool _gone = false;
  @override
  void dispose() {
    _gone = true;
    super.dispose();
  }

  void _tell() {
    if (!_gone) notifyListeners();
  }

  void _write(Unsent u) => _store.set(u.name, {'title': u.title, 'act': u.act, 'problem': u.problem});

  /// Saves it on the phone first. The server hears of it when there is a connection, and nobody at the door has to wait for that.
  void act(String title, Map what) {
    final now = DateTime.now().toUtc();
    var number = now.microsecondsSinceEpoch;
    // A clock that was set back must not change the order.
    if (unsent.lastOrNull case final last?) {
      final before = int.parse(last.name.substring(5));
      if (number <= before) number = before + 1;
    }
    final entry = Unsent('wait-${'$number'.padLeft(18, '0')}', title, {...what, 'key': newKey(), 'at': now.toIso8601String()});
    _write(entry);
    unsent.add(entry);
    _tell();
    unawaited(_soon());
  }

  void again(Unsent entry) {
    entry.problem = null;
    _write(entry);
    _tell();
    unawaited(_soon());
  }

  void drop(Unsent entry) {
    _store.remove(entry.name);
    unsent.remove(entry);
    _tell();
  }

  Future<void>? _refreshing;

  /// Sends what waits, then gets the newest route.
  Future<void> refresh() => _refreshing ??= _load().whenComplete(() => _refreshing = null);

  /// What is being sent now may have started before the newest step was added.
  Future<void> _soon() async {
    await _refreshing;
    await refresh();
  }

  Future<void> _load() async {
    loadProblem = '';
    try {
      await _send();
      final next = Drive(await _call('GET', '/api/delivery/drive') as Map);
      _known = next;
      knownAt = DateTime.now().toUtc().toIso8601String();
      _store.set('drive', next.j);
      _store.set('drive-at', knownAt);
      await _sendSpots();
    } on Unreachable {
      // Everything is on the phone and goes out later.
    } on Problem catch (p) {
      if (p.status != 401) loadProblem = p.message;
    }
    _tell();
  }

  Future<dynamic> _call(String method, String path, [Object? body, Duration patience = const Duration(seconds: 15)]) async {
    try {
      final answer = await _ask(method, path, body, patience);
      online = true;
      return answer;
    } on Unreachable {
      online = false;
      rethrow;
    } on Problem {
      online = true;
      rethrow;
    }
  }

  /// Oldest first and one at a time, as a stop can only be finished after the route has started.
  Future<void> _send() async {
    while (true) {
      final entry = unsent.where((u) => u.problem == null).firstOrNull;
      if (entry == null) return;
      try {
        final answer = await _call('POST', '/api/delivery/drive/act', entry.act, const Duration(seconds: 60)) as Map;
        // Kept as known at once, so nothing jumps back before the new route is here.
        if (_known != null) {
          _known = overlay(_known!, [entry.act]);
          _store.set('drive', _known!.j);
        }
        drop(entry);
        if (answer['note'] case final String note) say?.call(note, false);
      } on Problem catch (p) {
        if (p.later) rethrow;
        entry.problem = '$p';
        _write(entry);
        say?.call('$p', true);
        _tell();
      }
    }
  }

  void chooseMap(String app) {
    mapApp = app;
    _store.set('drive-map', app);
    _tell();
  }

  // ---- where the driver is: only while a route runs, only when they allowed it, and only while this app is open

  Map _spots = {'route': '', 'spots': <dynamic>[]};
  ({double lat, double lng})? here;

  void spot(double lat, double lng, double accuracy, DateTime at) {
    here = (lat: lat, lng: lng);
    final route = running?.id;
    if (route == null || accuracy > 200) return;
    if (_spots['route'] != route) _spots = {'route': route, 'spots': <dynamic>[]};
    final all = _spots['spots'] as List;
    // Twice a minute is enough to follow a route, and is kind to the battery.
    if (all.isNotEmpty && at.difference(DateTime.parse((all.last as Map)['at'] as String)).inSeconds < 30) return;
    all.add({'at': at.toUtc().toIso8601String(), 'lat': lat, 'lng': lng, 'accuracy': accuracy.round()});
    if (all.length > 1000) all.removeRange(0, all.length - 1000);
    _store.set('drive-spots', _spots);
  }

  Future<void> _sendSpots() async {
    final batch = (_spots['spots'] as List).length;
    if (batch == 0) return;
    final sent = _spots;
    await _call('POST', '/api/delivery/drive/spots', sent);
    (sent['spots'] as List).removeRange(0, batch);
    _store.set('drive-spots', _spots);
  }

  Future<void> share(bool on) async {
    await _call('PUT', '/api/delivery/drive/share', {'on': on});
    if (!on) {
      here = null;
      _spots = {'route': '', 'spots': <dynamic>[]};
      _store.remove('drive-spots');
    }
    await refresh();
  }
}
