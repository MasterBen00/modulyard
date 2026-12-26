import 'package:flutter/material.dart' hide Page;

import '../core/format.dart';
import '../core/session.dart';
import '../core/store.dart';
import '../core/ui.dart';

/// Arriving and leaving, the last days, and how much leave is left.
class TimePage extends StatelessWidget {
  const TimePage({super.key});

  Future<(Map, List<Map>)> load(Session session) async {
    final me = await session.ask('GET', '/api/hr/me') as Map;
    final today = session.format.today();
    final from = DateTime.parse('${today}T00:00:00Z').subtract(const Duration(days: 6)).toIso8601String().substring(0, 10);
    final time = await session.ask('GET', '/api/hr/people/${me['id']}/time?from=$from&to=$today') as Map;
    return (me, (time['days'] as List).cast<Map>().reversed.toList());
  }

  @override
  Widget build(BuildContext context) {
    final session = Signed.read(context);
    final format = session.format;
    return Loaded(
      load: () => load(session),
      show: (context, found, reload) {
        final (me, days) = found;
        final since = me['clockedInAt'] as String?;
        final leave = (me['balances'] as List).cast<Map>().where((b) => ['earned', 'balance'].any((n) => num.parse('${b[n]}') != 0)).toList();
        return [
          Panel(
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text(since == null ? 'You are not at work' : 'At work since ${format.clock(since)}', style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w600)),
              const SizedBox(height: 2),
              Text(since == null ? 'Press the button when you start.' : format.moment(since), style: context.quiet),
              const SizedBox(height: 16),
              Doing(
                label: since == null ? 'I arrive' : 'I leave', icon: since == null ? Icons.login : Icons.logout, quiet: since != null,
                work: () async {
                  // The time is that of the server, so this needs a connection.
                  try {
                    await session.ask('POST', '/api/hr/me/punch', {'direction': since == null ? 'IN' : 'OUT', 'key': newKey()});
                    if (context.mounted) context.say(since == null ? 'You arrived' : 'You left');
                  } finally {
                    await reload();
                  }
                },
              ),
            ]),
          ),
          Panel(
            title: 'The last 7 days', padding: EdgeInsets.zero,
            child: Column(children: [
              for (final (i, d) in days.indexed) ...[if (i > 0) const Divider(), _Day(d, format)],
            ]),
          ),
          if (leave.isNotEmpty)
            Panel(
              title: 'Leave you have',
              child: Column(children: [
                for (final b in leave) Padding(padding: const EdgeInsets.symmetric(vertical: 6), child: Row(children: [Expanded(child: Text(b['name'] as String)), Text('${format.number(b['balance'])} ${num.parse('${b['balance']}') == 1 ? 'day' : 'days'}', style: const TextStyle(fontWeight: FontWeight.w600))]))
              ]),
            ),
          Text('Was something wrong or forgotten? Ask for a correction, or for leave, under My HR in the browser.', style: context.quiet),
        ];
      },
    );
  }
}

class _Day extends StatelessWidget {
  const _Day(this.day, this.format);
  final Map day;
  final Format format;
  @override
  Widget build(BuildContext context) {
    final f = day['figures'] as Map;
    final sessions = (day['sessions'] as List).cast<Map>();
    final date = f['date'] as String;
    final name = const ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'][DateTime.parse(date).weekday - 1];
    final late = f['lateMinutes'] as int;
    final about = sessions.isNotEmpty
        ? sessions.map((s) => '${s['from'] ?? '?'} to ${s['to'] ?? 'now'}').join(', ')
        : f['holiday'] as String? ?? (num.parse('${f['paidLeave']}') + num.parse('${f['unpaidLeave']}') > 0 ? 'Leave' : f['dayOff'] == true ? 'Day off' : 'No times');
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      child: Row(children: [
        Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text('$name, ${format.date(date)}', style: const TextStyle(fontWeight: FontWeight.w500)), Text(about, style: context.quiet), if (late > 0) Text('${hours(late)} late', style: TextStyle(color: context.warning, fontSize: 14))])),
        Text(hours(f['workedMinutes'] as int), style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600)),
      ]),
    );
  }
}
