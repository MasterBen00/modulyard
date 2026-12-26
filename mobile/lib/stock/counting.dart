import 'dart:async';

import 'package:flutter/foundation.dart';

import '../core/api.dart';
import '../core/store.dart';
import '../delivery/driver.dart' show Ask;

/// One stock count on this phone. Scanning and typing work without a connection, as the codes of this count are kept with it.
class Counting extends ChangeNotifier {
  Counting(this.id, this._ask, this._store) {
    if (_store.get('count-$id') case final Map kept) _kept = kept;
  }
  static const type = 'inventory.stock_count';
  final String id;
  final Ask _ask;
  final Store _store;

  /// record: the last answer of the server; codes: what a scan can mean; mine: what was counted here and not sent, by line; ready: finish after sending.
  Map _kept = {'record': null, 'codes': <dynamic>[], 'mine': <String, dynamic>{}, 'ready': false};
  bool online = true, busy = false;

  /// Someone looks at it right now.
  bool watched = false;

  /// Lines that somebody else counted differently in the meantime: line, theirs and mine.
  List<({String line, String theirs, String mine})> clashes = [];
  Map? place;

  Map? get record => _kept['record'] as Map?;
  Map get values => record!['values'] as Map;
  Map get _mine => _kept['mine'] as Map;
  bool get unsent => _mine.isNotEmpty || _kept['ready'] == true;
  bool get ready => _kept['ready'] == true;
  bool get counting => record != null && values['state'] == 'COUNTING' && !ready;
  bool _codesAreNew = false;

  /// A count gets its number only when it is approved, so until then its place says which one it is.
  static String title(Map record) {
    final labels = record['labels'] as Map? ?? const {}, number = (record['values'] as Map)['number'];
    return number == null || number == 'Draft' ? '${labels['warehouseId'] ?? 'Stock count'}' : '$number';
  }

  List<Map> get lines => (values['lines'] as List? ?? []).cast();
  String? counted(Map line) => (_mine.containsKey(line['id']) ? (_mine[line['id']] as Map)['mine'] : line['counted'])?.toString();
  int get left => lines.where((l) => counted(l) == null).length;

  bool _gone = false;
  @override
  void dispose() {
    _gone = true;
    super.dispose();
  }

  void _save() {
    _store.set('count-$id', _kept);
    if (!_gone) notifyListeners();
  }

  /// @param amount null when nobody has looked at this line yet
  void write(Map line, String? amount) {
    final key = line['id'] as String;
    final before = _mine.containsKey(key) ? (_mine[key] as Map)['before'] : line['counted'];
    if (_same(before, amount)) {
      _mine.remove(key);
    } else {
      _mine[key] = {'before': before, 'mine': amount};
    }
    _save();
  }

  /// Adds one scanned thing. Returns what to tell the person, and whether it went wrong.
  ({String text, bool bad, String? line}) scan(String code) {
    ({String text, bool bad, String? line}) no(String text) => (text: text, bad: true, line: null);
    final wanted = code.trim().toLowerCase();
    final all = (_kept['codes'] as List).cast<Map>().where((c) => (c['code'] as String).toLowerCase() == wanted).map((c) => c['scanned'] as Map).toList();
    if (all.isEmpty) return no('$code is not on this list. Add a line for it on the count itself.');
    final s = all.first;
    if (s['kind'] == 'PLACE') {
      place = s;
      if (!_gone) notifyListeners();
      return (text: 'You are at ${s['locationName']}.', bad: false, line: null);
    }
    if (s['kind'] == 'LOT' && all.where((x) => x['kind'] == 'LOT').map((x) => x['item']).toSet().length > 1) return no('Several items have the number $code. Type the amount in the list.');
    final of = lines.where((l) => l['itemId'] == s['item'] && (place == null || l['locationId'] == place!['location'])).toList();
    if (of.isEmpty) return no('${s['itemName']} is not on the list${place == null ? '' : ' for ${place!['locationName']}'}.');
    final lot = s['lot'] as String?;
    if (s['tracking'] != 'NONE' && lot == null) return (text: 'Now scan the ${s['tracking'] == 'SERIAL' ? 'serial' : 'batch'} number of ${s['itemName']}.', bad: false, line: null);
    final hits = of.where((l) => lot == null || '${l['lot'] ?? ''}'.toLowerCase() == lot.toLowerCase()).toList();
    if (hits.isEmpty) return no('${s['itemName']} $lot is not on this list. Add a line for it on the count itself.');
    // The same goods on two shelves: only the person knows which one this is.
    if (place == null && hits.map((l) => l['locationId']).toSet().length > 1) return no('${s['itemName']} lies in several places. Scan the shelf first, or choose it above.');
    final line = hits.first;
    final before = counted(line);
    if (s['tracking'] == 'SERIAL' && before != null && num.parse(before) > 0) return no('$lot was already counted.');
    final sum = _add(before ?? '0', '${s['quantity']}');
    write(line, sum);
    return (text: '${s['itemName']}${lot == null ? '' : ', $lot'}: $sum', bad: false, line: line['id'] as String);
  }

  void choosePlace(Map? next) {
    place = next;
    if (!_gone) notifyListeners();
  }

  /// Finishes the count as soon as there is a connection.
  Future<void> finish() {
    _kept['ready'] = true;
    _save();
    return refresh();
  }

  void open() {
    _kept['ready'] = false;
    _save();
  }

  /// @param mine whether what was counted on this phone wins
  Future<void> settle(bool mine) {
    for (final c in clashes) {
      if (mine) {
        (_mine[c.line] as Map)['before'] = c.theirs;
      } else {
        _mine.remove(c.line);
      }
    }
    clashes = [];
    _save();
    return refresh();
  }

  Future<void>? _refreshing;
  Future<void> refresh() => _refreshing ??= _load().whenComplete(() => _refreshing = null);

  Future<void> _load() async {
    busy = true;
    if (!_gone) notifyListeners();
    try {
      final path = '/api/records/$type/$id';
      for (var tries = 0; tries < 3; tries++) {
        _kept['record'] = ((await _ask('GET', path)) as Map)['record'];
        online = true;
        if (values['state'] != 'COUNTING') {
          // Someone else finished or cancelled it. Nothing counted here can be used any more.
          final lost = _mine.isNotEmpty;
          _mine.clear();
          _kept['ready'] = false;
          _save();
          if (lost) throw Problem('This count was finished or cancelled by someone else. What you counted since then was not added.', 409);
          return;
        }
        // Once each time the app starts, as someone may have added a barcode since.
        if (!_codesAreNew) _kept['codes'] = await _ask('GET', '/api/inventory/counts/$id/codes');
        _codesAreNew = true;
        _merge();
        _save();
        if (clashes.isNotEmpty) return;
        if (_mine.isNotEmpty) {
          final sent = {for (final e in _mine.entries) e.key: (e.value as Map)['mine']};
          try {
            await _ask('PUT', path, {
              'version': record!['version'],
              'values': {
                'lines': [
                  for (final l in lines) {for (final e in l.entries) if (!'${e.key}'.endsWith('Label')) e.key: e.key == 'counted' ? counted(l) : e.value}
                ],
              },
            });
          } on Problem catch (p) {
            // Someone saved at the same moment. Take their version and try again.
            if (p.status == 409 && tries < 2) continue;
            rethrow;
          }
          // What was counted while this was on its way stays here for the next time.
          for (final l in lines) {
            final key = l['id'] as String;
            if (!sent.containsKey(key)) continue;
            l['counted'] = sent[key];
            final now = _mine[key] as Map?;
            if (now == null || _same(now['mine'], sent[key])) {
              _mine.remove(key);
            } else {
              now['before'] = sent[key];
            }
          }
          _save();
          if (_mine.isNotEmpty) continue;
          record!['version'] = null;
        }
        if (ready) {
          try {
            await _ask('POST', '$path/actions/finish');
          } on Problem catch (p) {
            if (!p.later) _kept['ready'] = false;
            _save();
            rethrow;
          }
          _kept['ready'] = false;
          _kept['record'] = ((await _ask('GET', path)) as Map)['record'];
          _save();
        }
        return;
      }
    } on Unreachable {
      online = false;
    } finally {
      busy = false;
      if (!_gone) notifyListeners();
    }
  }

  void _merge() {
    clashes = [];
    final now = {for (final l in lines) l['id'] as String: l};
    _mine.removeWhere((key, _) => !now.containsKey(key));
    for (final MapEntry(:key, :value) in Map.of(_mine).entries) {
      final theirs = now[key]!['counted'];
      final change = value as Map;
      if (_same(theirs, change['mine'])) {
        _mine.remove(key);
      } else if (!_same(theirs, change['before'])) {
        clashes.add((line: key as String, theirs: '${theirs ?? 'nothing'}', mine: '${change['mine'] ?? 'nothing'}'));
      }
    }
  }
}

bool _same(Object? a, Object? b) => a == null || b == null ? a == b : num.tryParse('$a') == num.tryParse('$b');

String _add(String a, String b) {
  // Amounts have at most six decimals, so whole millionths are exact.
  BigInt whole(String n) {
    final [i, ...r] = n.split('.');
    return BigInt.parse(i + (r.firstOrNull ?? '').padRight(6, '0').substring(0, 6));
  }

  final text = (whole(a) + whole(b)).toString().padLeft(7, '0');
  return '${text.substring(0, text.length - 6)}.${text.substring(text.length - 6)}'.replaceFirst(RegExp(r'\.?0+$'), '');
}
