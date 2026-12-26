import 'package:flutter/material.dart' hide Page;

import '../core/api.dart';
import '../core/format.dart';
import '../core/session.dart';
import '../core/ui.dart';

/// Something that waits for a yes or a no.
class Asked {
  Asked(this.title, this.about, this.type, this.record, this.path, this.yes);
  final String title, about, type, record, path;

  /// The office asks "approve", the HR pages ask "yes".
  final String yes;
}

/// What waits for this person: general approvals, and requests of their team.
Future<List<Asked>> waitingFor(Session session) async {
  final all = [
    for (final a in (await session.ask('GET', '/api/my-approvals') as List).cast<Map>())
      if (a['canDecide'] == true) Asked(a['title'] as String, session.format.moment(a['at'] as String?), a['recordType'] as String, a['recordId'] as String, '/api/approvals/${a['id']}', 'approve')
  ];
  if (!session.has('hr')) return all;
  try {
    for (final r in ((await session.ask('GET', '/api/hr/team') as Map)['waiting'] as List).cast<Map>()) {
      final extra = [
        if (r['days'] != null) '${session.format.number(r['days'])} ${num.parse('${r['days']}') == 1 ? 'day' : 'days'}',
        if (r['amount'] != null) session.format.money(r['amount'], r['currency'] as String?),
      ];
      all.add(Asked('${r['employee']}: ${r['title']}', [if ('${r['about'] ?? ''}'.isNotEmpty) '${r['about']}'.replaceAllMapped(RegExp(r'\d{4}-\d\d-\d\d'), (d) => session.format.date(d[0])), ...extra].join(', '), r['type'] as String, r['id'] as String, '/api/hr/requests/${r['type']}/${r['id']}/decide', 'yes'));
    }
  } on Problem catch (p) {
    // Someone who leads nobody has no team page.
    if (p.status == 401 || p.status >= 500) rethrow;
  }
  return all;
}

class ApprovalsPage extends StatelessWidget {
  const ApprovalsPage({super.key});
  @override
  Widget build(BuildContext context) {
    final session = Signed.read(context);
    return Loaded(
      load: () => waitingFor(session),
      show: (context, all, reload) => [
        if (all.isEmpty)
          const Nothing(Icons.task_alt, 'Nothing waits for you', 'Pull down to look again.')
        else
          Panel(
            padding: EdgeInsets.zero,
            child: Column(children: [
              for (final (i, a) in all.indexed) ...[
                if (i > 0) const Divider(),
                ListTile(
                  title: Text(a.title, style: const TextStyle(fontWeight: FontWeight.w500)), subtitle: a.about.isEmpty ? null : Text(a.about, style: context.quiet), trailing: const Icon(Icons.chevron_right),
                  onTap: () async {
                    final done = await Navigator.push<bool>(context, MaterialPageRoute(builder: (_) => DecidePage(a)));
                    if (done == true) await reload();
                  },
                ),
              ],
            ]),
          ),
      ],
    );
  }
}

/// What every record has, and nobody needs to decide.
const _noise = {'createdAt', 'updatedAt', 'ownerId', 'state'};

/// The whole record, and the two buttons.
class DecidePage extends StatefulWidget {
  const DecidePage(this.asked, {super.key});
  final Asked asked;
  @override
  State<DecidePage> createState() => _DecidePageState();
}

class _DecidePageState extends State<DecidePage> {
  final note = TextEditingController();
  @override
  void dispose() {
    note.dispose();
    super.dispose();
  }

  Future<void> decide(bool yes) async {
    final session = Signed.read(context);
    await session.ask('POST', widget.asked.path, {widget.asked.yes: yes, 'note': note.text.trim().isEmpty ? null : note.text.trim()});
    if (!mounted) return;
    context.say(yes ? 'Approved' : 'Not approved');
    Navigator.pop(context, true);
  }

  Future<(Map, Map)> load() async {
    final session = Signed.read(context);
    final types = (await session.ask('GET', '/api/records') as List).cast<Map>();
    final type = types.firstWhere((t) => t['key'] == widget.asked.type, orElse: () => {'fields': <dynamic>[], 'title': ''});
    if (widget.asked.yes == 'yes') return (type, await session.ask('GET', '/api/hr/requests/${widget.asked.type}/${widget.asked.record}') as Map);
    return (type, (await session.ask('GET', '/api/records/${widget.asked.type}/${widget.asked.record}') as Map)['record'] as Map);
  }

  @override
  Widget build(BuildContext context) {
    final format = Signed.read(context).format;
    return Scaffold(
      appBar: AppBar(title: Text(widget.asked.title)),
      body: SafeArea(
        child: Column(children: [
          Expanded(
            child: Loaded(
              load: load,
              show: (context, found, _) {
                final (type, record) = found;
                final fields = (type['fields'] as List).cast<Map>();
                final values = record['values'] as Map, labels = record['labels'] as Map? ?? const {};
                final away = (record['conflicts'] as List? ?? []).cast<Map>();
                return [
                  Panel(
                    title: type['title'] as String?,
                    child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                      for (final f in fields)
                        if (f['kind'] != 'LINES' && !_noise.contains(f['name']) && values[f['name']] != false)
                          if (shown(f, values[f['name']], labels[f['name']] as String?, format) case final text when text.isNotEmpty) Line(f['title'] as String, text)
                    ]),
                  ),
                  if ((record['before'] as List? ?? []).cast<Map>() case final now when now.isNotEmpty) Panel(title: 'Times of that day now', child: Text(now.map((s) => '${s['from'] ?? '?'} to ${s['to'] ?? '?'}').join(', '))),
                  if (away.isNotEmpty) Panel(title: 'Others who are away', child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [for (final a in away.take(14)) Line(format.date(a['day'] as String?), (a['names'] as List).join(', '))])),
                  for (final f in fields)
                    if (f['kind'] == 'LINES')
                      if ((values[f['name']] as List? ?? []).cast<Map>() case final rows when rows.isNotEmpty)
                        Panel(
                          title: f['title'] as String, padding: EdgeInsets.zero,
                          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                            for (final (i, row) in rows.take(100).indexed) ...[
                              if (i > 0) const Divider(),
                              Padding(padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12), child: _Row(f, row, format)),
                            ],
                            if (rows.length > 100) Padding(padding: const EdgeInsets.all(16), child: Text('${rows.length - 100} more. Open it in the browser to see all.', style: context.quiet)),
                          ]),
                        ),
                  TextField(controller: note, minLines: 2, maxLines: 5, maxLength: 1000, decoration: const InputDecoration(labelText: 'Note', helperText: 'The person who asked can read this.')),
                ];
              },
            ),
          ),
          const Divider(),
          Padding(
            padding: const EdgeInsets.all(12),
            child: Row(spacing: 10, children: [
              Expanded(child: Doing(label: 'Refuse', icon: Icons.close, quiet: true, bad: true, work: () => decide(false))),
              Expanded(child: Doing(label: 'Approve', icon: Icons.check, work: () => decide(true))),
            ]),
          ),
        ]),
      ),
    );
  }
}

/// One line of an order or claim: what it is, then everything else in small print.
class _Row extends StatelessWidget {
  const _Row(this.field, this.row, this.format);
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
