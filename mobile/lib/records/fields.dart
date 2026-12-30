import 'package:flutter/material.dart' hide Page;

import '../core/format.dart';
import '../core/session.dart';
import '../core/ui.dart';

/// The kinds of records this person may see. The server describes them, so a new module shows up here by itself.
class Types {
  Types(this.session);
  final Session session;
  List<Map> all = [];
  Map<String, String> modules = {};

  Map? of(String? key) => all.where((t) => t['key'] == key).firstOrNull;

  Future<void> load() async {
    final [types, titles] = await Future.wait([session.ask('GET', '/api/records'), session.ask('GET', '/api/company/modules')]);
    all = (types as List).cast<Map>();
    modules = {for (final m in (titles as List).cast<Map>()) m['key'] as String: m['title'] as String};
  }

  /// What people need on the road comes first, the rest by name.
  static const _often = ['contacts', 'crm', 'sales', 'helpdesk'];

  List<(String, List<Map>)> get grouped {
    int place(String k) => _often.contains(k) ? _often.indexOf(k) : _often.length;
    String title(String k) => modules[k] ?? 'More';
    final keys = {...all.map(moduleOf)}.toList()..sort((a, b) => place(a) != place(b) ? place(a) - place(b) : title(a).compareTo(title(b)));
    return [for (final k in keys) (title(k), all.where((t) => moduleOf(t) == k).toList())];
  }

  static String moduleOf(Map type) => (type['key'] as String).split('.').first;
}

List<Map> fieldsOf(Map type) => (type['fields'] as List).cast<Map>();
Map? fieldOf(Map type, String? name) => fieldsOf(type).where((f) => f['name'] == name).firstOrNull;
bool isEmpty(Object? v) => v == null || v == '' || v == false || v is List && v.isEmpty;

/// Some fields count only while another field has a certain value.
bool counts(Map field, Map values) {
  final only = field['only'] as Map?;
  if (only == null) return true;
  final other = '${values[only['field']] ?? ''}', wanted = only['values'] as List;
  return wanted.isEmpty ? other.isNotEmpty && other != 'false' : wanted.contains('*') || wanted.contains(other);
}

/// What a new record starts with.
Object? startOf(Map field, Format format) {
  if (field['kind'] == 'LINES') return <Map>[];
  if (field['start'] case final String start) return start == 'TODAY' ? format.today() : field['kind'] == 'YES_NO' ? start == 'true' : start;
  return field['kind'] == 'YES_NO' && field['custom'] != true ? false : null;
}

String nameOf(Map type, Map record, Format format) {
  final field = fieldOf(type, type['nameField'] as String?);
  final text = field == null ? '' : shown(field, (record['values'] as Map)[field['name']], (record['labels'] as Map?)?[field['name']] as String?, format);
  return text.isEmpty ? type['title'] as String : text;
}

/// Every record has these. They matter in lists that sort by them, not to a reader.
const technical = {'createdAt', 'updatedAt'};

/// One line of an order or claim: what it is, then everything else in small print.
class RowText extends StatelessWidget {
  const RowText(this.field, this.row, this.format, {super.key});
  final Map field, row;
  final Format format;
  @override
  Widget build(BuildContext context) {
    final parts = [
      for (final f in (field['lines'] as List).cast<Map>())
        if (shown(f, row[f['name']], row['${f['name']}Label'] as String?, format) case final text when text.isNotEmpty) (f['title'] as String, text)
    ];
    if (parts.isEmpty) return const Text('Empty');
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(parts.first.$2, style: const TextStyle(fontWeight: FontWeight.w500)), if (parts.length > 1) Text(parts.skip(1).map((p) => '${p.$1}: ${p.$2}').join(' · '), style: context.quiet)]);
  }
}

/// The value of a field in words, or nothing.
String shown(Map field, Object? value, String? label, Format format) {
  if (value == null || value == '' || value is List && value.isEmpty) return '';
  return switch (field['kind']) {
    'TAGS' => (value as List).join(', '),
    'MONEY' => format.money(value),
    'WHOLE_NUMBER' || 'DECIMAL' => format.number(value),
    'DATE' => format.date(value as String),
    'MOMENT' => format.moment(value as String),
    'YES_NO' => value == true ? 'Yes' : 'No',
    'CHOICE' => (field['choices'] as List).cast<Map>().where((c) => c['value'] == value).firstOrNull?['title'] as String? ?? '$value',
    'LINK' => label ?? 'Unknown',
    'FILE' => 'File',
    'LINES' => '',
    _ => '$value',
  };
}
