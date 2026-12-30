import 'dart:async';

import 'package:flutter/material.dart' hide Page;

import '../core/api.dart';
import '../core/format.dart';
import '../core/ui.dart';
import 'fields.dart';
import 'form_page.dart';
import 'record_page.dart';

/// One list, with a search and, where records move through steps, a button for each step.
class ListPage extends StatefulWidget {
  const ListPage(this.types, this.type, {super.key});
  final Types types;
  final Map type;
  @override
  State<ListPage> createState() => _ListPageState();
}

class _ListPageState extends State<ListPage> {
  final words = TextEditingController();
  late final Map? steps = ['stageId', 'state', 'status'].map((n) => fieldOf(widget.type, n)).nonNulls.where((f) => f['kind'] == 'LINK' || f['kind'] == 'CHOICE').firstOrNull;
  late final about = fieldsOf(widget.type).where((f) => f['inList'] == true && f['name'] != widget.type['nameField'] && !technical.contains(f['name']) && f['kind'] != 'LINES' && f['kind'] != 'FILE').toList();
  Timer? wait;
  List<Map> groups = [];
  Object? step;
  List<Map>? rows;
  int total = 0, turn = 0;
  Object? problem;
  bool more = false;

  String get key => widget.type['key'] as String;

  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  @override
  void dispose() {
    wait?.cancel();
    words.dispose();
    super.dispose();
  }

  Map query(int page, {bool all = false}) => {
        'search': words.text.trim().isEmpty ? null : words.text.trim(),
        'filters': [if (step != null && !all) {'field': steps!['name'], 'operator': 'is', 'value': step}],
        'sort': widget.type['sort'], 'archived': false, 'page': page, 'size': 30,
      };

  /// [next] adds the following page to what is there.
  Future<void> load({bool next = false}) async {
    final session = Signed.read(context), mine = ++turn, page = next ? (rows!.length / 30).ceil() : 0;
    if (next) setState(() => more = true);
    try {
      final found = await session.ask('POST', '/api/records/$key/find', query(page)) as Map;
      final by = next || steps == null ? null : (await session.ask('POST', '/api/records/$key/groups', {'query': query(0, all: true), 'field': steps!['name']}) as List).cast<Map>();
      if (!mounted || mine != turn) return;
      final got = (found['rows'] as List).cast<Map>();
      setState(() {
        // A record added meanwhile moves the pages, so one can come twice.
        final known = next ? {for (final r in rows!) r['id']} : const <Object?>{};
        rows = [if (next) ...rows!, ...got.where((r) => !known.contains(r['id']))];
        total = found['total'] as int;
        if (by != null) groups = by.where((g) => g['value'] != null).toList();
        problem = null;
      });
    } on Exception catch (e) {
      if (mounted && mine == turn) setState(() => problem = e);
    } finally {
      if (mounted && next) setState(() => more = false);
    }
  }

  void typed(String _) {
    wait?.cancel();
    wait = Timer(const Duration(milliseconds: 350), () => unawaited(load()));
  }

  String title(Map group) => group['label'] as String? ?? (steps!['choices'] as List? ?? []).cast<Map>().where((c) => c['value'] == group['value']).firstOrNull?['title'] as String? ?? '${group['value']}';

  Future<void> open(Widget page) async {
    await Navigator.push(context, MaterialPageRoute<void>(builder: (_) => page));
    if (mounted) await load();
  }

  @override
  Widget build(BuildContext context) {
    final format = Signed.read(context).format;
    return Scaffold(
      appBar: AppBar(title: Text(widget.type['pluralTitle'] as String)),
      floatingActionButton: widget.type['canCreate'] == true ? FloatingActionButton.extended(onPressed: () => open(FormPage(widget.types, widget.type)), icon: const Icon(Icons.add), label: const Text('New')) : null,
      body: SafeArea(
        child: Page(reload: load, children: [
          TextField(controller: words, onChanged: typed, textInputAction: TextInputAction.search, decoration: const InputDecoration(prefixIcon: Icon(Icons.search), labelText: 'Search')),
          if (groups.length > 1 || step != null)
            Wrap(spacing: 8, children: [
              ChoiceChip(label: const Text('All'), selected: step == null, onSelected: (_) { setState(() => step = null); unawaited(load()); }),
              for (final g in groups)
                ChoiceChip(label: Text('${title(g)} (${g['count']})'), selected: step == g['value'], onSelected: (on) { setState(() => step = on ? g['value'] : null); unawaited(load()); }),
            ]),
          if (problem != null) Nothing(problem is Unreachable ? Icons.cloud_off_outlined : Icons.error_outline, problem is Unreachable ? 'No connection' : 'This did not work', '$problem', again: load),
          if (rows == null && problem == null) const Padding(padding: EdgeInsets.all(48), child: Center(child: CircularProgressIndicator())),
          if (rows case final found?)
            if (found.isEmpty)
              if (problem == null) Nothing(Icons.inbox_outlined, 'Nothing here', words.text.isEmpty && step == null ? 'There are no ${(widget.type['pluralTitle'] as String).toLowerCase()} yet.' : 'Nothing fits this search.') else const SizedBox()
            else ...[
              Panel(
                padding: EdgeInsets.zero,
                child: Column(children: [
                  for (final (i, r) in found.indexed) ...[
                    if (i > 0) const Divider(),
                    ListTile(
                      title: Text(nameOf(widget.type, r, format), style: const TextStyle(fontWeight: FontWeight.w500)), subtitle: _about(context, r, format), trailing: const Icon(Icons.chevron_right),
                      onTap: () => open(RecordPage(widget.types, widget.type, r['id'] as String)),
                    ),
                  ],
                ]),
              ),
              if (found.length < total)
                OutlinedButton(onPressed: more ? null : () => load(next: true), child: Text(more ? 'Loading' : 'Show more (${total - found.length} left)'))
              else
                Center(child: Text(count(total, 'record'), style: context.quiet)),
              // The button for a new one must not cover the last row.
              const SizedBox(height: 48),
            ],
        ]),
      ),
    );
  }

  Widget? _about(BuildContext context, Map row, Format format) {
    final values = row['values'] as Map, labels = row['labels'] as Map? ?? const {};
    final parts = [
      for (final f in about)
        if (values[f['name']] != false)
          if (shown(f, values[f['name']], labels[f['name']] as String?, format) case final text when text.isNotEmpty) f['kind'] == 'YES_NO' ? f['title'] as String : text
    ];
    return parts.isEmpty ? null : Text(parts.take(4).join(' · '), maxLines: 2, overflow: TextOverflow.ellipsis, style: context.quiet);
  }
}
