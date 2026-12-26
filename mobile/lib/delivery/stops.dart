import 'dart:convert';

import 'package:crypto/crypto.dart';

import '../core/format.dart';

/// What the server sends about the routes of a driver. Money and weights are text, so nothing is rounded.
extension type Stop(Map j) {
  String get id => j['id'] as String;
  String get job => j['job'] as String;
  String get number => j['number'] as String;
  String get kind => j['kind'] as String;
  String get recipient => j['recipient'] as String;
  String get address => j['address'] as String;
  String get state => j['state'] as String;
  String get window => j['window'] as String? ?? '';
  int get parcels => j['parcels'] as int;
  String? get weight => j['weight']?.toString();
  String get cashDue => '${j['cashDue'] ?? '0'}';
  String get eta => j['eta'] as String;
  String? get finishedAt => j['finishedAt'] as String?;
  num? get lat => j['lat'] as num?;
  num? get lng => j['lng'] as num?;
  bool get near => j['near'] == true;
  bool get open => state == 'OPEN' || state == 'ARRIVED';
}

extension type DriveStop(Map j) {
  Stop get stop => Stop(j['stop'] as Map);
  String? get phone => j['phone'] as String?;
  String? get goods => j['goods'] as String?;
  String? get instructions => j['instructions'] as String?;
  String get proof => j['proof'] as String;
  String get codeCheck => j['codeCheck'] as String;
  List<String> get barcodes => (j['barcodes'] as List).cast();
  String? get failedBecause => j['failedBecause'] as String?;
}

extension type DriveRoute(Map j) {
  String get id => j['id'] as String;
  String get number => j['number'] as String;
  String get date => j['date'] as String;
  String get state => j['state'] as String;
  String get startTime => j['startTime'] as String;
  String? get vehicle => j['vehicle'] as String?;
  String? get acceptedAt => j['acceptedAt'] as String?;
  String get end => j['end'] as String;

  /// What to look at before leaving. Empty when nothing is asked, or when it is done.
  List<String> get toCheck => j['checked'] == true ? const [] : ((j['checkPoints'] ?? const []) as List).cast();
  String get km => '${j['km']}';
  List<DriveStop> get stops => (j['stops'] as List).cast<Map>().map(DriveStop.new).toList();
}

extension type Drive(Map j) {
  Map? get me => j['me'] as Map?;
  bool get shares => me?['shareLocation'] == true;
  String get today => j['today'] as String;
  String get currency => j['currency'] as String;
  Map? get purse => j['purse'] as Map?;
  List<Map> get cash => (j['cash'] as List).cast();
  List<Map> get reasons => (j['reasons'] as List).cast();
  int get locationDays => j['locationDays'] as int;
  List<DriveRoute> get routes => (j['routes'] as List).cast<Map>().map(DriveRoute.new).toList();

  /// The running route first, then the planned ones, then what is finished.
  List<DriveRoute> get sorted {
    const order = {'RUNNING': 0, 'PLANNED': 1, 'DONE': 2};
    return routes..sort((a, b) => order[a.state] != order[b.state] ? order[a.state]!.compareTo(order[b.state]!) : a.date.compareTo(b.date));
  }
}

/// The work of the driver with everything they did that the server does not know yet.
Drive overlay(Drive drive, Iterable<Map> acts) {
  if (acts.isEmpty) return drive;
  final next = Drive(jsonDecode(jsonEncode(drive.j)) as Map);
  for (final a in acts) {
    final at = a['at'] as String;
    final route = next.routes.where((r) => a['routeId'] != null ? r.id == a['routeId'] : r.stops.any((s) => s.stop.id == a['stopId'])).firstOrNull;
    if (route == null) continue;
    switch (a['kind']) {
      case 'ACCEPT':
        route.j['acceptedAt'] ??= at;
      case 'CHECK':
        route.j['checked'] = true;
      case 'START' when route.state == 'PLANNED':
        route.j['state'] = 'RUNNING';
        route.j['startedAt'] = at;
        route.j['acceptedAt'] ??= at;
      case 'END' when route.state == 'RUNNING':
        route.j['state'] = 'DONE';
        route.j['stops'] = [for (final s in route.stops) if (!s.stop.open) s.j];
    }
    final found = route.stops.where((s) => s.stop.id == a['stopId']).firstOrNull;
    if (found == null || !found.stop.open) continue;
    void finish(String state) => found.stop.j
      ..['state'] = state
      ..['finishedAt'] = at
      ..['arrivedAt'] ??= at;
    switch (a['kind']) {
      case 'ARRIVE':
        found.stop.j['state'] = 'ARRIVED';
        found.stop.j['arrivedAt'] = at;
      case 'DONE':
        finish('DONE');
        found.j['cashCollected'] = a['cash'] ?? '0';
        if (next.purse != null && a['cash'] != null) {
          for (final name in ['held', 'collected']) {
            next.purse![name] = plus('${next.purse![name]}', a['cash'] as String);
          }
        }
      case 'FAILED':
        finish('FAILED');
        found.j['failedBecause'] = next.reasons.where((r) => r['id'] == a['reasonId']).firstOrNull?['name'];
    }
  }
  return next;
}

/// Whether this is the code of the customer. The server always checks it too.
bool codeFits(String job, String code, String check) => sha256.convert(utf8.encode('$job:$code')).toString() == check;

/// What is wrong with a finished stop before it is kept, by field. The same rules as on the server, so nothing comes back hours later.
Map<String, String> missing(DriveStop s, {required String cash, required String note, required String code, required int photos, required bool signature, required int scanned, required String Function(String) money}) {
  final found = <String, String>{};
  final due = double.parse(s.stop.cashDue);
  if (due > 0) {
    final typed = typedNumber(cash);
    if (typed == null) {
      found['cash'] = 'Enter an amount. Enter 0 when nothing was paid.';
    } else if (double.parse(typed) > due) {
      found['cash'] = 'Only ${money(s.stop.cashDue)} is due.';
    } else if (double.parse(typed) < due && note.trim().isEmpty) {
      found['note'] = 'Say why it is less.';
    }
  }
  if (code.isNotEmpty && !codeFits(s.stop.job, code, s.codeCheck)) found['code'] = 'This is not the code of this delivery. Ask the customer to look in the newest message.';
  final all = s.barcodes.isNotEmpty && scanned == s.barcodes.length;
  switch (s.proof) {
    case 'PHOTO' when photos == 0:
      found['photos'] = 'Take a photo first.';
    case 'SIGNATURE' when !signature:
      found['signature'] = 'Ask for a signature first.';
    case 'CODE' when code.isEmpty:
      found['code'] = 'Ask the customer for the code first.';
    case 'BARCODE' when scanned < s.barcodes.length:
      found['barcodes'] = 'Scan every parcel first.';
    case 'ANY' when photos == 0 && !signature && code.isEmpty && !all:
      found['proof'] = 'Add a photo, a signature, the code or a scan first.';
  }
  return found;
}

/// Links to a map app. The driver chooses, and nothing is sent before they tap it.
const mapApps = {'phone': 'The map app of this phone', 'google': 'Google Maps', 'osm': 'OpenStreetMap'};
Uri mapLink(String app, Stop s) {
  final spot = s.lat != null && s.lng != null && !s.near ? '${s.lat},${s.lng}' : null;
  final address = Uri.encodeComponent(s.address);
  return Uri.parse(switch (app) {
    'google' => 'https://www.google.com/maps/dir/?api=1&destination=${spot == null ? address : Uri.encodeComponent(spot)}',
    'osm' => spot == null ? 'https://www.openstreetmap.org/search?query=$address' : 'https://www.openstreetmap.org/directions?to=${s.lat}%2C${s.lng}',
    _ => 'geo:${spot == null ? '0,0?q=$address' : '$spot?q=$spot'}',
  });
}
