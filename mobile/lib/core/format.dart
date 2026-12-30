import 'package:intl/intl.dart';
import 'package:timezone/data/latest_all.dart' as zones;
import 'package:timezone/timezone.dart' as tz;

/// Shows numbers, days and moments the way the company chose, exactly like the web app.
class Format {
  Format(Map company)
      : _southAsian = company['numberFormat'] == 'south_asian',
        _dates = '${company['dateFormat']}',
        currency = company['currencyCode'] as String? ?? 'USD',
        _zone = _find(company['timeZone'] as String?);
  final bool _southAsian;
  final String _dates, currency;
  final tz.Location _zone;
  static bool _ready = false;

  static tz.Location _find(String? name) {
    if (!_ready) zones.initializeTimeZones();
    _ready = true;
    return tz.timeZoneDatabase.locations[name] ?? tz.UTC;
  }

  /// The text of the server stays exact, as amounts must not go through floating point.
  String number(Object? value, [int? decimals]) {
    if (value == null || value == '') return '';
    var text = '$value';
    final negative = text.startsWith('-');
    if (negative) text = text.substring(1);
    if (!RegExp(r'^\d+(\.\d+)?$').hasMatch(text)) return '$value';
    var [whole, ...rest] = text.split('.');
    var part = rest.firstOrNull ?? '';
    if (decimals == null) {
      part = part.replaceFirst(RegExp(r'0+$'), '');
    } else if (part.length > decimals) {
      final up = part.codeUnitAt(decimals) >= 53;
      final all = (BigInt.parse(whole + part.substring(0, decimals)) + (up ? BigInt.one : BigInt.zero)).toString().padLeft(decimals + 1, '0');
      whole = all.substring(0, all.length - decimals);
      part = all.substring(all.length - decimals);
    } else {
      part = part.padRight(decimals, '0');
    }
    final last = whole.length <= 3 ? whole : whole.substring(whole.length - 3);
    var first = whole.substring(0, whole.length - last.length);
    final groups = <String>[last];
    final size = _southAsian ? 2 : 3;
    while (first.isNotEmpty) {
      final from = first.length > size ? first.length - size : 0;
      groups.insert(0, first.substring(from));
      first = first.substring(0, from);
    }
    return '${negative && RegExp('[1-9]').hasMatch(whole + part) ? '-' : ''}${groups.join(',')}${part.isEmpty ? '' : '.$part'}';
  }

  String money(Object? value, [String? code]) {
    final text = number(value, NumberFormat.simpleCurrency(name: code ?? currency).decimalDigits ?? 2);
    return code == null || text.isEmpty ? text : '$code $text';
  }

  /// A day is plain text such as "2027-01-31", and never shifts with a time zone.
  String date(String? day) {
    if (day == null || day.length < 10) return '';
    final [y, m, d] = day.substring(0, 10).split('-');
    return switch (_dates) {
      'dd/MM/yyyy' => '$d/$m/$y',
      'MM/dd/yyyy' => '$m/$d/$y',
      'yyyy-MM-dd' => '$y-$m-$d',
      _ => '${int.parse(d)} ${const ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'][int.parse(m) - 1]} $y',
    };
  }

  String clock(String? moment) => moment == null ? '' : DateFormat('HH:mm').format(tz.TZDateTime.from(DateTime.parse(moment), _zone));
  String moment(String? moment) => moment == null ? '' : '${date(DateFormat('yyyy-MM-dd').format(tz.TZDateTime.from(DateTime.parse(moment), _zone)))}, ${clock(moment)}';
  /// What the clock of the company shows at this moment, for a picker.
  DateTime wall(String moment) {
    final at = tz.TZDateTime.from(DateTime.parse(moment), _zone);
    return DateTime(at.year, at.month, at.day, at.hour, at.minute);
  }

  /// The moment at which the clock of the company shows this.
  String atWall(DateTime wall) => tz.TZDateTime(_zone, wall.year, wall.month, wall.day, wall.hour, wall.minute).toUtc().toIso8601String();
  String today() => DateFormat('yyyy-MM-dd').format(tz.TZDateTime.now(_zone));
}

String count(int n, String one, [String? many]) => '$n ${n == 1 ? one : many ?? '${one}s'}';

/// 450 becomes "7:30".
String hours(int minutes) => '${minutes ~/ 60}:${'${minutes % 60}'.padLeft(2, '0')}';

/// "1,250.5" as the server wants it, or null when it is no amount.
String? typedNumber(String text) {
  final plain = text.replaceAll(RegExp(r'[,\s]'), '');
  return RegExp(r'^\d{1,13}(\.\d{1,6})?$').hasMatch(plain) ? plain : null;
}

/// Whole and exact.
String plus(String a, String b) {
  int places(String n) => n.contains('.') ? n.length - n.indexOf('.') - 1 : 0;
  final most = places(a) > places(b) ? places(a) : places(b);
  BigInt whole(String n) => BigInt.parse(n.replaceFirst('.', '') + '0' * (most - places(n)));
  final sum = whole(a) + whole(b);
  final digits = sum.abs().toString().padLeft(most + 1, '0');
  final text = most == 0 ? digits : '${digits.substring(0, digits.length - most)}.${digits.substring(digits.length - most)}';
  return sum.isNegative ? '-$text' : text;
}
