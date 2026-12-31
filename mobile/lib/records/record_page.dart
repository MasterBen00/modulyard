import 'package:flutter/material.dart' hide Page;
import 'package:url_launcher/url_launcher.dart';

import '../core/ui.dart';
import 'fields.dart';
import 'form_page.dart';
import 'ticket.dart';

/// One record: what it says, what can be done with it, what was said about it, and what belongs to it.
class RecordPage extends StatelessWidget {
  const RecordPage(this.types, this.type, this.id, {super.key});
  final Types types;
  final Map type;
  final String id;

  @override
  Widget build(BuildContext context) {
    final session = Signed.read(context), format = session.format;
    final path = '/api/records/${type['key']}/$id';
    return Scaffold(
      appBar: AppBar(title: Text(type['title'] as String)),
      body: SafeArea(
        child: Loaded<Map>(
          load: () async => await session.ask('GET', path) as Map,
          show: (context, one, reload) {
            final record = one['record'] as Map, values = record['values'] as Map, labels = record['labels'] as Map? ?? const {};
            final fields = fieldsOf(type).where((f) => !technical.contains(f['name']) && counts(f, values)).toList();
            final locked = one['lockReason'] as String?;
            return [
              Panel(
                child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                  Text(nameOf(type, record, format), style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w600)),
                  if (record['archived'] == true) Text('Archived', style: context.quiet),
                  if (locked != null) Padding(padding: const EdgeInsets.only(top: 8), child: Text(locked, style: context.quiet)),
                  if (type['canEdit'] == true && one['canEdit'] != false && locked == null && record['archived'] != true)
                    Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: OutlinedButton.icon(
                        icon: const Icon(Icons.edit_outlined, size: 20), label: const Text('Change'),
                        onPressed: () async {
                          await Navigator.push(context, MaterialPageRoute<void>(builder: (_) => FormPage(types, type, record: record)));
                          await reload();
                        },
                      ),
                    ),
                  for (final a in (one['actions'] as List).cast<Map>())
                    Padding(
                      padding: const EdgeInsets.only(top: 10),
                      child: Doing(
                        label: a['title'] as String, quiet: true,
                        work: () async {
                          if (a['confirm'] == true && !await sure(context, '${a['title']}?', 'This cannot always be taken back.', a['title'] as String)) return;
                          await session.ask('POST', '$path/actions/${a['key']}');
                          if (context.mounted) context.say('${a['title']}: done');
                          await reload();
                        },
                      ),
                    ),
                ]),
              ),
              if (type['key'] == 'helpdesk.ticket') TicketTalk(id, changed: reload),
              Panel(
                title: 'Details',
                child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                  for (final f in fields)
                    if (f['kind'] != 'LINES' && f['name'] != type['nameField'] && !isEmpty(values[f['name']]))
                      if (shown(f, values[f['name']], labels[f['name']] as String?, format) case final text when text.isNotEmpty) _value(context, f, values[f['name']], text),
                ]),
              ),
              for (final f in fields)
                if (f['kind'] == 'LINES')
                  if ((values[f['name']] as List? ?? []).cast<Map>() case final rows when rows.isNotEmpty)
                    Panel(
                      title: f['title'] as String, padding: EdgeInsets.zero,
                      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                        for (final (i, row) in rows.take(100).indexed) ...[
                          if (i > 0) const Divider(),
                          Padding(padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12), child: RowText(f, row, format)),
                        ],
                        if (rows.length > 100) Padding(padding: const EdgeInsets.all(16), child: Text('${rows.length - 100} more. Open it in the browser to see all.', style: context.quiet)),
                      ]),
                    ),
              _Belongs(types, path),
              _Comments(path),
            ];
          },
        ),
      ),
    );
  }

  /// A phone number can be called, an email written to, and another record opened.
  Widget _value(BuildContext context, Map field, Object? value, String text) {
    final line = Line(field['title'] as String, text);
    final (IconData, VoidCallback)? press = switch (field['kind']) {
      'PHONE' => (Icons.call_outlined, () => launchUrl(Uri(scheme: 'tel', path: '$value'))),
      'EMAIL' => (Icons.mail_outline, () => launchUrl(Uri(scheme: 'mailto', path: '$value'))),
      'LINK' when types.of(field['linkTo'] as String?) != null => (Icons.chevron_right, () => Navigator.push(context, MaterialPageRoute<void>(builder: (_) => RecordPage(types, types.of(field['linkTo'] as String?)!, '$value')))),
      _ => null,
    };
    if (press == null) return line;
    return InkWell(onTap: press.$2, child: Row(children: [Expanded(child: line), Icon(press.$1, size: 20, color: Theme.of(context).colorScheme.primary)]));
  }
}

/// Records of other modules that point at this one.
class _Belongs extends StatefulWidget {
  const _Belongs(this.types, this.path);
  final Types types;
  final String path;
  @override
  State<_Belongs> createState() => _BelongsState();
}

class _BelongsState extends State<_Belongs> {
  late final Future<List<Map>> found = Signed.read(context).ask('GET', '${widget.path}/linked').then((a) => (a as List).cast<Map>());
  @override
  Widget build(BuildContext context) => FutureBuilder(
        future: found,
        builder: (context, now) {
          final all = (now.data ?? []).where((l) => widget.types.of(l['type'] as String?) != null).toList();
          if (all.isEmpty) return const SizedBox();
          return Panel(
            title: 'Belongs to it', padding: EdgeInsets.zero,
            child: Column(children: [
              for (final l in all)
                ExpansionTile(
                  title: Text('${l['title']} (${l['total']})'), subtitle: Text('${l['field']}', style: context.quiet), shape: const Border(),
                  children: [
                    for (final o in (l['latest'] as List).cast<Map>())
                      ListTile(title: Text('${o['label']}'), trailing: const Icon(Icons.chevron_right), onTap: () => Navigator.push(context, MaterialPageRoute<void>(builder: (_) => RecordPage(widget.types, widget.types.of(l['type'] as String?)!, o['id'] as String)))),
                  ],
                ),
            ]),
          );
        },
      );
}

class _Comments extends StatefulWidget {
  const _Comments(this.path);
  final String path;
  @override
  State<_Comments> createState() => _CommentsState();
}

class _CommentsState extends State<_Comments> {
  final text = TextEditingController();
  List<Map> all = [];

  @override
  void initState() {
    super.initState();
    load().ignore();
  }

  @override
  void dispose() {
    text.dispose();
    super.dispose();
  }

  Future<void> load() async {
    final next = (await Signed.read(context).ask('GET', '${widget.path}/comments') as List).cast<Map>();
    if (mounted) setState(() => all = next);
  }

  Future<void> send() async {
    if (text.text.trim().isEmpty) return;
    await Signed.read(context).ask('POST', '${widget.path}/comments', {'text': text.text.trim(), 'mentions': <String>[]});
    text.clear();
    await load();
  }

  @override
  Widget build(BuildContext context) {
    final format = Signed.read(context).format;
    return Panel(
      title: 'Comments for colleagues',
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 10, children: [
        TextField(controller: text, minLines: 1, maxLines: 5, decoration: const InputDecoration(labelText: 'Write a comment')),
        Doing(label: 'Add the comment', quiet: true, work: send),
        for (final c in all.take(20)) Line('${c['person']}, ${format.moment(c['at'] as String?)}', '${c['text']}'),
      ]),
    );
  }
}
