import 'dart:async';

import 'package:flutter/material.dart' hide Page;

import '../core/api.dart';
import '../core/capture.dart';
import '../core/format.dart';
import '../core/session.dart';
import '../core/store.dart';
import '../core/ui.dart';
import 'counting.dart';

/// Every count on this phone. Each has one place in memory, so two screens never write over each other.
class Counts extends ChangeNotifier {
  Counts(this.session) : _store = session.store {
    for (final name in _store.names('count-')) {
      of(name.substring(6));
    }
  }
  final Session session;
  final Store _store;
  final _open = <String, Counting>{};
  bool _gone = false;

  Counting of(String id) => _open.putIfAbsent(id, () => Counting(id, session.ask, _store)..addListener(_tell));
  int get unsent => _open.values.where((c) => c.unsent).length;
  List<Counting> get here => _open.values.where((c) => c.record != null && (c.counting || c.unsent)).toList();

  void _tell() {
    if (!_gone) notifyListeners();
  }

  @override
  void dispose() {
    _gone = true;
    for (final c in _open.values) {
      c.dispose();
    }
    super.dispose();
  }

  /// Sends what waits. Problems show on the count itself.
  Future<void> send() async {
    for (final c in _open.values.where((c) => c.unsent).toList()) {
      try {
        await c.refresh();
      } on Problem {
        // Shown when it is opened.
      }
    }
  }

  Future<List<Map>> load() async {
    await send();
    final found = ((await session.ask('POST', '/api/records/${Counting.type}/find', {
      'filters': [
        {'field': 'state', 'operator': 'is', 'value': 'COUNTING'}
      ],
      'size': 50,
    }) as Map)['rows'] as List)
        .cast<Map>();
    // A count that is over is not needed on the phone any more.
    final now = found.map((r) => r['id']).toSet();
    for (final id in _open.keys.where((id) => !now.contains(id) && !_open[id]!.unsent && !_open[id]!.watched).toList()) {
      _open.remove(id)!.dispose();
      _store.remove('count-$id');
    }
    return found;
  }
}

class CountsPage extends StatefulWidget {
  const CountsPage(this.counts, {super.key});
  final Counts counts;
  @override
  State<CountsPage> createState() => _CountsPageState();
}

class _CountsPageState extends State<CountsPage> {
  List<Map>? found;
  Object? problem;
  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  Future<void> load() async {
    try {
      final next = await widget.counts.load();
      if (mounted) setState(() { found = next; problem = null; });
    } on Exception catch (e) {
      if (mounted) setState(() => problem = e);
    }
  }

  Future<void> open(String id) async {
    await Navigator.push<void>(context, MaterialPageRoute(builder: (_) => CountPage(widget.counts.of(id))));
    await load();
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: widget.counts,
        builder: (context, _) {
          final here = {for (final c in widget.counts.here) c.id: c};
          final rows = problem == null && found != null
              ? [...found!, for (final c in here.values) if (!found!.any((r) => r['id'] == c.id)) c.record!]
              : [for (final c in here.values) c.record!];
          return Page(reload: load, children: [
            if (problem is Unreachable) Panel(edge: context.warning, child: const Text('No connection. You see the counts that are on this phone.')) else if (problem != null) Panel(edge: context.warning, child: Text('$problem')),
            if (found == null && problem == null) const Padding(padding: EdgeInsets.all(48), child: Center(child: CircularProgressIndicator())),
            if (rows.isEmpty && (found != null || problem != null)) const Nothing(Icons.inventory_2_outlined, 'No count is going on', 'Someone starts a count under Stock counts in the browser. Open it here once while you have a connection.'),
            if (rows.isNotEmpty)
              Panel(
                padding: EdgeInsets.zero,
                child: Column(children: [
                  for (final (i, r) in rows.indexed) ...[
                    if (i > 0) const Divider(),
                    ListTile(
                      title: Text(Counting.title(r), style: const TextStyle(fontWeight: FontWeight.w500)),
                      subtitle: Text([Signed.read(context).format.date((r['values'] as Map)['date'] as String?), for (final f in ['locationId', 'categoryId']) ?(r['labels'] as Map)[f], if (here[r['id']]?.unsent ?? false) 'not sent yet'].join(', '), style: context.quiet),
                      trailing: Icon(here.containsKey(r['id']) ? Icons.offline_pin_outlined : Icons.chevron_right, semanticLabel: here.containsKey(r['id']) ? 'On this phone' : null), onTap: () => open(r['id'] as String),
                    ),
                  ],
                ]),
              ),
          ]);
        },
      );
}

/// Counting shelf by shelf, with or without a connection.
class CountPage extends StatefulWidget {
  const CountPage(this.count, {super.key});
  final Counting count;
  @override
  State<CountPage> createState() => _CountPageState();
}

class _CountPageState extends State<CountPage> {
  Counting get c => widget.count;
  ({String text, bool bad, String? line})? last;
  String problem = '';
  Timer? later;

  @override
  void initState() {
    super.initState();
    c.watched = true;
    unawaited(refresh());
  }

  @override
  void dispose() {
    later?.cancel();
    c.watched = false;
    if (c.unsent) unawaited(c.refresh().catchError((_) {}));
    super.dispose();
  }

  Future<void> refresh([Future<void> Function()? work]) async {
    try {
      await (work ?? c.refresh)();
      problem = '';
    } on Problem catch (p) {
      problem = '$p';
    }
    if (mounted) setState(() {});
  }

  /// Sends a little after the last change, not after every scan.
  void changed() {
    later?.cancel();
    later = Timer(const Duration(seconds: 6), () => unawaited(refresh()));
  }

  bool scan(String code) {
    final result = c.scan(code);
    setState(() => last = result);
    if (result.line != null) changed();
    return result.bad;
  }

  Future<void> type(Map line) async {
    final text = TextEditingController(text: c.counted(line) ?? '');
    final unit = line['itemIdLabel'];
    final typed = await showDialog<String>(
      context: context,
      builder: (context) {
        String? wrong;
        return StatefulBuilder(builder: (context, set) {
          void ok() {
            if (text.text.trim().isEmpty) return Navigator.pop(context, '');
            final n = typedNumber(text.text);
            n == null ? set(() => wrong = 'Enter an amount, or nothing when you did not look yet.') : Navigator.pop(context, n);
          }

          return AlertDialog(
            title: Text('$unit'),
            content: TextField(controller: text, autofocus: true, keyboardType: const TextInputType.numberWithOptions(decimal: true), onSubmitted: (_) => ok(), decoration: InputDecoration(labelText: 'Counted', errorText: wrong)),
            actions: [TextButton(onPressed: () => Navigator.pop(context), child: const Text('Cancel')), FilledButton(onPressed: ok, child: const Text('Save'))],
          );
        });
      },
    );
    if (typed == null) return;
    c.write(line, typed.isEmpty ? null : typed);
    changed();
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: c,
        builder: (context, _) {
          final format = Signed.read(context).format;
          final record = c.record;
          final places = <String, String>{if (record != null) for (final l in c.lines) if (l['locationId'] != null) l['locationId'] as String: '${l['locationIdLabel'] ?? 'Unknown'}'};
          final rows = record == null ? <Map>[] : c.lines.where((l) => c.place == null || l['locationId'] == c.place!['location']).toList();
          return Scaffold(
            appBar: AppBar(title: Text(record == null ? 'Stock count' : Counting.title(record))),
            body: Page(reload: refresh, children: [
              if (problem.isNotEmpty) Panel(edge: Theme.of(context).colorScheme.error, child: Text(problem, style: context.bad)),
              if (record == null && c.busy) const Padding(padding: EdgeInsets.all(48), child: Center(child: CircularProgressIndicator())),
              if (record == null && !c.busy) Nothing(Icons.cloud_off_outlined, 'This count is not on the phone yet', 'Open it once while you have a connection.', again: refresh),
              if (record != null) ...[
                Row(children: [
                  Icon(!c.online ? Icons.cloud_off_outlined : c.unsent ? Icons.cloud_upload_outlined : Icons.cloud_done_outlined, size: 20, color: c.online ? Theme.of(context).colorScheme.onSurfaceVariant : context.warning),
                  const SizedBox(width: 8),
                  Expanded(child: Text(!c.online ? (c.unsent ? 'No connection. What you count is kept on this phone.' : 'No connection. You can go on counting.') : c.unsent ? 'Not sent yet' : 'Everything is sent', style: context.quiet)),
                ]),
                if (c.clashes.isNotEmpty)
                  Panel(
                    title: 'Someone else counted this too', edge: context.warning,
                    child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                      for (final x in c.clashes) Line('${c.lines.firstWhere((l) => l['id'] == x.line)['itemIdLabel']}', 'They: ${x.theirs}. You: ${x.mine}.'),
                      const SizedBox(height: 10),
                      Row(spacing: 8, children: [Expanded(child: Doing(label: 'Keep theirs', quiet: true, work: () => refresh(() => c.settle(false)))), Expanded(child: Doing(label: 'Use mine', work: () => refresh(() => c.settle(true))))]),
                    ]),
                  ),
                if (c.counting) ...[
                  ScanBox(onScan: scan, label: 'Shelf, item or batch'),
                  if (last case final l?)
                    Semantics(liveRegion: true, child: Panel(edge: l.bad ? Theme.of(context).colorScheme.error : context.good, child: Text(l.text, style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600, color: l.bad ? Theme.of(context).colorScheme.error : null)))),
                  if (places.length > 1)
                    DropdownButtonFormField<String?>(
                      key: ValueKey(c.place?['location']), initialValue: places.containsKey(c.place?['location']) ? c.place!['location'] as String : null, isExpanded: true, decoration: const InputDecoration(labelText: 'You are at'),
                      items: [const DropdownMenuItem(child: Text('Every place')), for (final p in places.entries) DropdownMenuItem(value: p.key, child: Text(p.value, overflow: TextOverflow.ellipsis))],
                      onChanged: (id) => c.choosePlace(id == null ? null : {'location': id, 'locationName': places[id]}),
                    ),
                ] else if (!c.ready)
                  const Panel(child: Text('Counting is finished. Someone who may approve it looks at the differences now.'))
                else
                  Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [const Text('This count is finished on your phone, and goes out when there is a connection.'), const SizedBox(height: 10), OutlinedButton(onPressed: c.open, child: const Text('Go on counting'))])),
                Panel(
                  title: '${count(rows.length, 'line')}, ${rows.where((l) => c.counted(l) == null).length} not counted', padding: EdgeInsets.zero,
                  child: Column(children: [
                    for (final (i, l) in rows.indexed) ...[
                      if (i > 0) const Divider(),
                      ListTile(
                        selected: last?.line == l['id'], selectedTileColor: Theme.of(context).colorScheme.primary.withValues(alpha: .07), selectedColor: Theme.of(context).colorScheme.onSurface,
                        title: Text('${l['itemIdLabel'] ?? 'Unknown'}', style: const TextStyle(fontWeight: FontWeight.w500)),
                        subtitle: Text([?l['locationIdLabel'], ?l['lot'], if (l['expected'] != null) '${format.number(l['expected'])} expected'].join(' · '), style: context.quiet),
                        trailing: Text(c.counted(l) == null ? 'Not yet' : format.number(c.counted(l)), style: c.counted(l) == null ? context.quiet : const TextStyle(fontSize: 18, fontWeight: FontWeight.w600)), onTap: c.counting ? () => type(l) : null,
                      ),
                    ],
                  ]),
                ),
                if (c.counting)
                  Doing(
                    label: 'Finish counting', icon: Icons.flag_outlined,
                    work: () async {
                      if (!await sure(context, 'Finish counting?', c.left == 0 ? 'Every line is counted.' : '${count(c.left, 'line was', 'lines were')} not counted. Their stock stays as it is.', 'Finish')) return;
                      later?.cancel();
                      await refresh(c.finish);
                    },
                  ),
              ],
            ]),
          );
        },
      );
}
