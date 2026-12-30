import 'package:flutter/material.dart' hide Page;

import '../core/ui.dart';

/// The conversation of a help desk ticket, with the answer to the customer or a note for colleagues.
class TicketTalk extends StatefulWidget {
  const TicketTalk(this.id, {super.key, required this.changed});
  final String id;
  final Future<void> Function() changed;
  @override
  State<TicketTalk> createState() => _TicketTalkState();
}

class _TicketTalkState extends State<TicketTalk> {
  final text = TextEditingController();
  List<Map>? messages;
  List<Map> replies = [];
  Object? problem;
  bool note = false;
  String then = 'WAITING';

  @override
  void initState() {
    super.initState();
    load();
  }

  @override
  void dispose() {
    text.dispose();
    super.dispose();
  }

  String get path => '/api/m/helpdesk/tickets/${widget.id}';
  bool get mayAnswer => Signed.read(context).can('helpdesk.message.create');

  Future<void> load() async {
    final session = Signed.read(context);
    try {
      final talk = await session.ask('GET', path) as Map;
      final handy = mayAnswer ? (await session.ask('GET', '$path/handy') as Map)['replies'] as List : const <Map>[];
      if (mounted) setState(() { messages = (talk['messages'] as List).cast<Map>(); replies = handy.cast<Map>(); problem = null; });
    } on Exception catch (e) {
      if (mounted) setState(() => problem = e);
    }
  }

  Future<void> send() async {
    final session = Signed.read(context), said = text.text.trim();
    if (said.isEmpty) return context.say(note ? 'Write the note first.' : 'Write your answer first.', bad: true);
    if (note) {
      await session.ask('POST', '$path/note', {'text': said});
    } else {
      // With the last message we saw, the server can tell when the customer wrote in between.
      await session.ask('POST', '$path/reply', {'text': said, 'then': then, 'after': messages?.lastOrNull?['id'], 'anyway': false});
    }
    text.clear();
    if (mounted) context.say(note ? 'Note added' : 'Answer sent');
    await load();
    await widget.changed();
  }

  @override
  Widget build(BuildContext context) {
    final format = Signed.read(context).format, colors = Theme.of(context).colorScheme;
    return Panel(
      title: 'Conversation',
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 12, children: [
        if (problem != null) Text('$problem', style: context.bad),
        if (messages == null && problem == null) const Center(child: CircularProgressIndicator()),
        for (final m in messages ?? const <Map>[])
          Container(
            margin: EdgeInsets.only(left: m['kind'] == 'CUSTOMER' ? 0 : 28, right: m['kind'] == 'CUSTOMER' ? 28 : 0),
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(color: m['kind'] == 'NOTE' ? context.warning.withValues(alpha: .12) : m['kind'] == 'REPLY' ? colors.primary.withValues(alpha: .1) : colors.surfaceContainerHighest, borderRadius: BorderRadius.circular(10)),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text('${m['name'] ?? m['email'] ?? 'Customer'}${m['kind'] == 'NOTE' ? ', note for colleagues' : ''}, ${format.moment(m['at'] as String?)}', style: context.quiet.copyWith(fontSize: 13)),
              const SizedBox(height: 4),
              SelectableText('${m['text']}'),
            ]),
          ),
        if (mayAnswer) ...[
          SegmentedButton<bool>(segments: const [ButtonSegment(value: false, label: Text('Answer')), ButtonSegment(value: true, label: Text('Note'))], selected: {note}, onSelectionChanged: (s) => setState(() => note = s.first)),
          if (!note && replies.isNotEmpty)
            DropdownMenu<Map>(
              expandedInsets: EdgeInsets.zero, label: const Text('Saved reply'), requestFocusOnTap: false,
              dropdownMenuEntries: [for (final r in replies) DropdownMenuEntry(value: r, label: '${r['name']}')],
              onSelected: (r) => setState(() => text.text = [text.text.trim(), '${r?['text'] ?? ''}'].where((t) => t.isNotEmpty).join('\n\n')),
            ),
          TextField(controller: text, minLines: 3, maxLines: 10, decoration: InputDecoration(labelText: note ? 'Note for colleagues' : 'Answer to the customer')),
          if (!note)
            DropdownMenu<String>(
              expandedInsets: EdgeInsets.zero, label: const Text('Then'), initialSelection: then, requestFocusOnTap: false,
              dropdownMenuEntries: const [DropdownMenuEntry(value: 'WAITING', label: 'Wait for the customer'), DropdownMenuEntry(value: 'SOLVED', label: 'It is solved'), DropdownMenuEntry(value: 'OPEN', label: 'Keep it open')],
              onSelected: (v) => then = v ?? then,
            ),
          Doing(label: note ? 'Add the note' : 'Send the answer', icon: note ? Icons.sticky_note_2_outlined : Icons.send, work: send),
        ],
      ]),
    );
  }
}
