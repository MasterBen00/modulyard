import 'dart:async';

import 'package:flutter/material.dart' hide Page;

import '../core/format.dart';
import '../core/ui.dart';
import 'fields.dart';
import 'list_page.dart';
import 'record_page.dart';

/// Everything this person may see, found by words or by module.
class WorkPage extends StatefulWidget {
  const WorkPage({super.key});
  @override
  State<WorkPage> createState() => _WorkPageState();
}

class _WorkPageState extends State<WorkPage> {
  late final types = Types(Signed.read(context));
  final words = TextEditingController();
  Timer? wait;
  List<Map>? hits;
  Object? problem;

  @override
  void dispose() {
    wait?.cancel();
    words.dispose();
    super.dispose();
  }

  void typed(String text) {
    wait?.cancel();
    if (text.trim().length < 2) return setState(() { hits = null; problem = null; });
    wait = Timer(const Duration(milliseconds: 350), () => unawaited(search(text.trim())));
  }

  Future<void> search(String text) async {
    try {
      final found = (await types.session.ask('POST', '/api/search', {'text': text}) as List).cast<Map>();
      // An answer to older words must not replace a newer one.
      if (mounted && words.text.trim() == text) setState(() { hits = found; problem = null; });
    } on Exception catch (e) {
      if (mounted) setState(() => problem = e);
    }
  }

  List<String> get last => (types.session.store.get('lists') as List? ?? []).cast<String>();

  Future<void> open(Map type) async {
    final key = type['key'] as String;
    types.session.store.set('lists', [key, ...last.where((k) => k != key)].take(6).toList());
    await Navigator.push(context, MaterialPageRoute<void>(builder: (_) => ListPage(types, type)));
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) => Loaded(
        load: () async {
          await types.load();
          return types;
        },
        show: (context, _, _) => [
          TextField(controller: words, onChanged: typed, textInputAction: TextInputAction.search, decoration: const InputDecoration(prefixIcon: Icon(Icons.search), labelText: 'Search everything')),
          if (problem != null) Text('$problem', style: context.bad),
          if (hits case final found?)
            if (found.isEmpty)
              const Nothing(Icons.search_off, 'Nothing found', 'Try fewer or other words.')
            else
              Panel(
                padding: EdgeInsets.zero,
                child: Column(children: [
                  for (final (i, h) in found.indexed) ...[
                    if (i > 0) const Divider(),
                    ListTile(
                      title: Text('${h['name']}'), subtitle: Text('${h['typeTitle']}', style: context.quiet), trailing: const Icon(Icons.chevron_right),
                      onTap: () {
                        if (types.of(h['type'] as String?) case final type?) Navigator.push(context, MaterialPageRoute<void>(builder: (_) => RecordPage(types, type, h['id'] as String)));
                      },
                    ),
                  ],
                ]),
              )
          else ...[
            if (last.map(types.of).nonNulls.toList() case final used when used.isNotEmpty) Panel(title: 'Used last', padding: EdgeInsets.zero, child: _Lists(used, open)),
            for (final (title, lists) in types.grouped)
              Panel(
                padding: EdgeInsets.zero,
                child: ExpansionTile(key: PageStorageKey(title), title: Text(title, style: const TextStyle(fontWeight: FontWeight.w600)), subtitle: Text(count(lists.length, 'list'), style: context.quiet), shape: const Border(), children: [const Divider(), _Lists(lists, open)]),
              ),
          ],
        ],
      );
}

class _Lists extends StatelessWidget {
  const _Lists(this.types, this.open);
  final List<Map> types;
  final void Function(Map type) open;
  @override
  Widget build(BuildContext context) => Column(children: [
        for (final (i, t) in types.indexed) ...[
          if (i > 0) const Divider(),
          ListTile(title: Text(t['pluralTitle'] as String), trailing: const Icon(Icons.chevron_right), onTap: () => open(t)),
        ],
      ]);
}
