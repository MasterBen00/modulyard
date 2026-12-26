import 'dart:convert';
import 'dart:io';
import 'dart:math';

/// What one person keeps on this phone: what the app knows, and everything that was not sent yet.
/// Each value is a file of its own, written aside first, so a phone that dies never leaves half a file.
class Store {
  Store(this._folder);
  final Directory _folder;
  static final _safe = RegExp(r'^[A-Za-z0-9_-]+$');

  File _file(String name) {
    if (!_safe.hasMatch(name)) throw ArgumentError.value(name);
    return File('${_folder.path}/$name.json');
  }

  dynamic get(String name) {
    final file = _file(name);
    try {
      return file.existsSync() ? jsonDecode(file.readAsStringSync()) : null;
    } on FormatException {
      return null;
    }
  }

  void set(String name, Object? value) {
    _folder.createSync(recursive: true);
    final aside = File('${_folder.path}/$name.part');
    aside.writeAsStringSync(jsonEncode(value), flush: true);
    aside.renameSync(_file(name).path);
  }

  void remove(String name) {
    final file = _file(name);
    if (file.existsSync()) file.deleteSync();
  }

  /// The names that start like this, oldest first when they end with a number of the same length.
  List<String> names(String start) => _folder.existsSync()
      ? (_folder.listSync().map((f) => f.uri.pathSegments.last).where((n) => n.startsWith(start) && n.endsWith('.json')).map((n) => n.substring(0, n.length - 5)).toList()..sort())
      : [];
}

final _random = Random.secure();

/// A name for one step, so the server does it once even when it hears of it twice.
String newKey() {
  final b = List.generate(16, (_) => _random.nextInt(256));
  b[6] = (b[6] & 15) | 64;
  b[8] = (b[8] & 63) | 128;
  final h = b.map((x) => x.toRadixString(16).padLeft(2, '0')).join();
  return '${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}';
}
