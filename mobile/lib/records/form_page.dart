import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart' hide Page;

import '../core/api.dart';
import '../core/format.dart';
import '../core/ui.dart';
import 'fields.dart';
import 'record_page.dart';

/// A new record, or a change to one. Only what changed is sent, so what a colleague changed meanwhile stays.
class FormPage extends StatefulWidget {
  const FormPage(this.types, this.type, {super.key, this.record});
  final Types types;
  final Map type;
  final Map? record;
  @override
  State<FormPage> createState() => _FormPageState();
}

/// A long new form starts with these. The rest is one press away.
const _first = 8;

class _FormPageState extends State<FormPage> {
  late final Format format = Signed.read(context).format;
  late final fields = fieldsOf(widget.type).where((f) => f['readOnly'] != true && !technical.contains(f['name']) && f['kind'] != 'FILE').toList();
  late final Map<String, Object?> values;
  late final Map<String, String?> labels;
  late final String before;
  late final Map<String, String> opened;
  Map<String, String> wrong = {};
  String? problem;
  bool all = false, busy = false, done = false;

  @override
  void initState() {
    super.initState();
    final given = widget.record?['values'] as Map?;
    // A copy, so that leaving without saving changes nothing.
    values = {for (final f in fields) f['name'] as String: given == null ? startOf(f, format) : jsonDecode(jsonEncode(given[f['name']]))};
    labels = {...?(widget.record?['labels'] as Map?)?.cast<String, String?>()};
    // For a new record even the starting values are news to the server.
    opened = plain(values);
    before = jsonEncode(opened);
    // A message from the page before would cover the button for saving.
    WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted) ScaffoldMessenger.of(context).hideCurrentSnackBar(); });
  }

  /// Each value as text that can be compared. The names of links are not part of it.
  Map<String, String> plain(Map<String, Object?> from) => {for (final e in from.entries) e.key: jsonEncode(_bare(e.value))};
  static Object? _bare(Object? v) => v is List ? [for (final o in v) o is Map ? {for (final e in o.entries) if (!'${e.key}'.endsWith('Label')) e.key: e.value == '' ? null : e.value} : o] : v == '' ? null : v;

  bool get dirty => !done && jsonEncode(plain(values)) != before;

  Future<void> save() async {
    final session = Signed.read(context), path = '/api/records/${widget.type['key']}', now = plain(values);
    final changed = {
      for (final f in fields)
        if (widget.record == null ? !isEmpty(_bare(values[f['name']])) || values[f['name']] == false && f['start'] != null : now[f['name']] != opened[f['name']]) f['name'] as String: _bare(values[f['name']])
    };
    setState(() { busy = true; wrong = {}; problem = null; });
    try {
      if (widget.record case final record?) {
        if (changed.isNotEmpty) await session.ask('PUT', '$path/${record['id']}', {'version': record['version'], 'values': changed});
        done = true;
        if (!mounted) return;
        context.say('Saved');
        Navigator.pop(context);
      } else {
        final made = await session.ask('POST', path, changed) as Map;
        done = true;
        if (!mounted) return;
        context.say('Saved');
        await Navigator.pushReplacement(context, MaterialPageRoute<void>(builder: (_) => RecordPage(widget.types, widget.type, made['id'] as String)));
      }
    } on Problem catch (p) {
      if (mounted) {
        setState(() {
          wrong = p.fields;
          problem = p.fields.isEmpty ? p.message : 'Look at the fields marked in red.';
          // What is wrong must not be hidden.
          if (waiting.any((f) => wrong.keys.any((k) => k.split('.').first == f['name']))) all = true;
        });
      }
    } on Exception catch (e) {
      if (mounted) setState(() => problem = '$e');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  List<Map> get usable => fields.where((f) => counts(f, values)).toList();
  List<Map> get waiting {
    if (all || widget.record != null) return const [];
    final some = usable.skip(_first).where((f) => f['required'] != true && f['kind'] != 'LINES' && isEmpty(values[f['name']])).toList();
    return some.length < 4 ? const [] : some;
  }

  @override
  Widget build(BuildContext context) {
    final later = waiting;
    return PopScope(
      canPop: !dirty,
      onPopInvokedWithResult: (left, _) async {
        if (left || !await sure(context, 'Leave without saving?', 'What you typed here is lost.', 'Leave', no: 'Stay', bad: true) || !context.mounted) return;
        setState(() => done = true);
        Navigator.pop(context);
      },
      child: Scaffold(
        appBar: AppBar(title: Text(widget.record == null ? 'New ${(widget.type['title'] as String).toLowerCase()}' : 'Change ${(widget.type['title'] as String).toLowerCase()}')),
        body: SafeArea(
          child: Column(children: [
            Expanded(
              child: ListView(padding: const EdgeInsets.all(16), keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag, children: [
                for (final f in usable)
                  if (!later.contains(f))
                    Padding(
                      key: ValueKey(f['name']), padding: const EdgeInsets.only(bottom: 16),
                      child: f['kind'] == 'LINES'
                          ? _Lines(f, values, wrong, format, () => setState(() {}))
                          : ValueBox(field: f, value: values[f['name']], label: labels[f['name']], error: wrong[f['name']], format: format, change: (v, label) => setState(() { values[f['name'] as String] = v; labels[f['name'] as String] = label; })),
                    ),
                if (later.isNotEmpty) TextButton.icon(onPressed: () => setState(() => all = true), icon: const Icon(Icons.expand_more), label: Text('Show ${later.length} more fields')),
              ]),
            ),
            const Divider(),
            if (problem != null) Padding(padding: const EdgeInsets.fromLTRB(16, 12, 16, 0), child: Semantics(liveRegion: true, child: Text(problem!, style: context.bad))),
            Padding(padding: const EdgeInsets.all(12), child: SizedBox(width: double.infinity, child: FilledButton(onPressed: busy ? null : save, child: Text(busy ? 'Saving' : 'Save')))),
          ]),
        ),
      ),
    );
  }
}

/// The lines of an order or a list, each in a box of its own.
class _Lines extends StatelessWidget {
  const _Lines(this.field, this.values, this.wrong, this.format, this.changed);
  final Map field;
  final Map<String, Object?> values;
  final Map<String, String> wrong;
  final Format format;
  final VoidCallback changed;

  @override
  Widget build(BuildContext context) {
    final name = field['name'] as String;
    final rows = values[name] as List? ?? const [];
    final inside = (field['lines'] as List).cast<Map>().where((f) => f['readOnly'] != true && f['kind'] != 'FILE' && counts(f, values)).toList();
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 10, children: [
      Text(field['title'] as String, style: const TextStyle(fontWeight: FontWeight.w600)),
      if (wrong[name] != null) Text(wrong[name]!, style: context.bad),
      for (final (i, row) in rows.cast<Map>().indexed)
        Panel(
          key: ObjectKey(row),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 12, children: [
            for (final f in inside) ValueBox(field: f, value: row[f['name']], label: row['${f['name']}Label'] as String?, error: wrong['$name.$i.${f['name']}'], format: format, change: (v, label) { row[f['name']] = v; row['${f['name']}Label'] = label; changed(); }),
            TextButton.icon(onPressed: () { values[name] = [...rows]..removeAt(i); changed(); }, icon: const Icon(Icons.delete_outline), label: Text('Remove line ${i + 1}')),
          ]),
        ),
      OutlinedButton.icon(
        onPressed: () { values[name] = [...rows, <String, Object?>{for (final f in inside) f['name'] as String: startOf(f, format)}]; changed(); },
        icon: const Icon(Icons.add), label: const Text('Add a line'),
      ),
    ]);
  }
}

/// The right way to fill in any kind of field.
class ValueBox extends StatefulWidget {
  const ValueBox({super.key, required this.field, required this.value, required this.format, required this.change, this.label, this.error});
  final Map field;
  final Object? value;
  final String? label, error;
  final Format format;
  final void Function(Object? value, String? label) change;
  @override
  State<ValueBox> createState() => _ValueBoxState();
}

class _ValueBoxState extends State<ValueBox> {
  late final text = TextEditingController(text: switch (widget.value) {
    null => '',
    final List words => words.join(', '),
    // The server keeps "4.0000", which nobody wants to edit.
    final value when (widget.field['kind'] == 'DECIMAL' || widget.field['kind'] == 'MONEY') && '$value'.contains('.') => '$value'.replaceFirst(RegExp(r'\.?0+$'), ''),
    final value => '$value',
  });
  @override
  void dispose() {
    text.dispose();
    super.dispose();
  }

  InputDecoration look({Widget? end}) => InputDecoration(labelText: '${widget.field['title']}${widget.field['required'] == true ? ' (required)' : ''}', errorText: widget.error, suffixIcon: end);

  /// A box that opens something, and can be emptied.
  Widget choose(String shows, IconData icon, Future<void> Function() open) => InkWell(
        onTap: open, borderRadius: BorderRadius.circular(8),
        child: InputDecorator(
          isEmpty: shows.isEmpty,
          decoration: look(end: shows.isEmpty || widget.field['required'] == true ? Icon(icon) : IconButton(tooltip: 'Clear ${widget.field['title']}', icon: const Icon(Icons.close), onPressed: () => widget.change(null, null))),
          child: shows.isEmpty ? null : Text(shows, style: const TextStyle(fontSize: 16)),
        ),
      );

  Future<DateTime?> day(DateTime? now) => showDatePicker(context: context, initialDate: now ?? DateTime.parse(widget.format.today()), firstDate: DateTime(1900), lastDate: DateTime(2100));

  @override
  Widget build(BuildContext context) {
    final f = widget.field, v = widget.value;
    switch (f['kind']) {
      case 'YES_NO':
        return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          SwitchListTile(contentPadding: EdgeInsets.zero, title: Text(f['title'] as String), value: v == true, onChanged: (on) => widget.change(on, null)),
          if (widget.error != null) Text(widget.error!, style: context.bad),
        ]);
      case 'CHOICE':
        return DropdownButtonFormField<String>(
          initialValue: v as String?, isExpanded: true, decoration: look(),
          items: [
            if (f['required'] != true) const DropdownMenuItem(value: null, child: Text('None')),
            for (final c in (f['choices'] as List).cast<Map>()) DropdownMenuItem(value: c['value'] as String, child: Text(c['title'] as String, overflow: TextOverflow.ellipsis)),
          ],
          onChanged: (c) => widget.change(c, null),
        );
      case 'DATE':
        return choose(widget.format.date(v as String?), Icons.calendar_today_outlined, () async {
          final d = await day(DateTime.tryParse(v ?? ''));
          if (d != null) widget.change('${d.year.toString().padLeft(4, '0')}-${'${d.month}'.padLeft(2, '0')}-${'${d.day}'.padLeft(2, '0')}', null);
        });
      case 'MOMENT':
        return choose(widget.format.moment(v as String?), Icons.schedule, () async {
          final now = v == null ? null : widget.format.wall(v);
          final d = await day(now);
          if (d == null || !context.mounted) return;
          final t = await showTimePicker(context: context, initialTime: now == null ? const TimeOfDay(hour: 9, minute: 0) : TimeOfDay.fromDateTime(now));
          if (t != null) widget.change(widget.format.atWall(DateTime(d.year, d.month, d.day, t.hour, t.minute)), null);
        });
      case 'LINK':
        return choose(v == null ? '' : widget.label ?? 'Chosen', Icons.search, () async {
          final picked = await showModalBottomSheet<Map>(context: context, isScrollControlled: true, useSafeArea: true, builder: (_) => _Pick(f));
          if (picked != null) widget.change(picked['id'], picked['label'] as String?);
        });
    }
    final kind = f['kind'] as String;
    final number = kind == 'WHOLE_NUMBER' || kind == 'DECIMAL' || kind == 'MONEY';
    return TextField(
      controller: text, decoration: look().copyWith(helperText: kind == 'TAGS' ? 'Put a comma between them.' : null),
      minLines: kind == 'LONG_TEXT' ? 3 : 1, maxLines: kind == 'LONG_TEXT' ? 10 : 1,
      keyboardType: number ? const TextInputType.numberWithOptions(decimal: true, signed: true) : kind == 'EMAIL' ? TextInputType.emailAddress : kind == 'PHONE' ? TextInputType.phone : kind == 'LONG_TEXT' ? TextInputType.multiline : TextInputType.text,
      textCapitalization: kind == 'TEXT' || kind == 'LONG_TEXT' ? TextCapitalization.sentences : TextCapitalization.none, autocorrect: kind != 'EMAIL',
      onChanged: (t) => widget.change(kind == 'TAGS' ? [for (final w in t.split(',')) if (w.trim().isNotEmpty) w.trim()] : number ? t.replaceAll(RegExp(r'[,\s]'), '') : t, null),
    );
  }
}

/// Finds the record that a field points at.
class _Pick extends StatefulWidget {
  const _Pick(this.field);
  final Map field;
  @override
  State<_Pick> createState() => _PickState();
}

class _PickState extends State<_Pick> {
  Timer? wait;
  List<Map>? found;
  Object? problem;
  int turn = 0;

  @override
  void initState() {
    super.initState();
    unawaited(search(''));
  }

  @override
  void dispose() {
    wait?.cancel();
    super.dispose();
  }

  Future<void> search(String words) async {
    final mine = ++turn;
    try {
      final where = widget.field['linkWhere'] as String?;
      final next = (await Signed.read(context).ask('GET', '/api/records/${widget.field['linkTo']}/options?search=${Uri.encodeQueryComponent(words)}${where == null ? '' : '&where=${Uri.encodeQueryComponent(where)}'}') as List).cast<Map>();
      if (mounted && mine == turn) setState(() { found = next; problem = null; });
    } on Exception catch (e) {
      if (mounted && mine == turn) setState(() => problem = e);
    }
  }

  @override
  Widget build(BuildContext context) => FractionallySizedBox(
        heightFactor: .85,
        child: Padding(
          padding: EdgeInsets.fromLTRB(16, 16, 16, MediaQuery.viewInsetsOf(context).bottom),
          child: Column(children: [
            TextField(autofocus: true, decoration: InputDecoration(prefixIcon: const Icon(Icons.search), labelText: 'Find: ${widget.field['title']}'), onChanged: (t) { wait?.cancel(); wait = Timer(const Duration(milliseconds: 300), () => unawaited(search(t))); }),
            const SizedBox(height: 8),
            if (problem != null) Text('$problem', style: context.bad),
            if (found == null && problem == null) const Padding(padding: EdgeInsets.all(24), child: CircularProgressIndicator()),
            if (found?.isEmpty ?? false) Padding(padding: const EdgeInsets.all(24), child: Text('Nothing found.', style: context.quiet)),
            Expanded(child: ListView(children: [for (final o in found ?? const <Map>[]) ListTile(title: Text('${o['label']}'), onTap: () => Navigator.pop(context, o))])),
          ]),
        ),
      );
}
