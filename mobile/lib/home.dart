import 'dart:async';

import 'package:flutter/material.dart' hide Page;

import 'approvals/approvals_page.dart';
import 'attendance/time_page.dart';
import 'core/session.dart';
import 'core/ui.dart';
import 'delivery/deliveries_page.dart';
import 'delivery/driver.dart';
import 'records/work_page.dart';
import 'stock/count_page.dart';

/// The app of one person in one company. It shows only what this person may use.
class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with WidgetsBindingObserver {
  late final Session session = Signed.read(context);
  late final Driver? driver = session.has('delivery') && session.can('delivery.drive.view') ? Driver.of(session) : null;
  late final Counts? counts = session.has('inventory') && session.can('inventory.stock.view') && session.can('inventory.stock_count.edit') ? Counts(session) : null;
  Timer? timer;
  int at = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    driver?.say = (text, bad) {
      if (mounted) context.say(text, bad: bad);
    };
    refresh();
    timer = Timer.periodic(const Duration(seconds: 45), (_) => refresh());
  }

  @override
  void dispose() {
    timer?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    driver?.dispose();
    counts?.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) refresh();
  }

  void refresh() {
    if (WidgetsBinding.instance.lifecycleState case AppLifecycleState.paused || AppLifecycleState.hidden || AppLifecycleState.detached) return;
    if (driver != null) unawaited(driver!.refresh());
    if (counts != null) unawaited(counts!.send());
  }

  int get unsent => (driver?.unsent.length ?? 0) + (counts?.unsent ?? 0);

  @override
  Widget build(BuildContext context) {
    final me = Signed.of(context);
    final tabs = [
      (Icons.apps, 'Work', const WorkPage() as Widget),
      (Icons.task_alt, 'Approvals', const ApprovalsPage()),
      if (me.has('hr') && me.can('hr.self.create')) (Icons.schedule, 'Time', const TimePage()),
      if (counts != null) (Icons.inventory_2_outlined, 'Counting', CountsPage(counts!)),
      if (driver != null) (Icons.local_shipping_outlined, 'Deliveries', DeliveriesPage(driver!)),
    ];
    final now = at < tabs.length ? at : 0;
    return Scaffold(
      appBar: AppBar(actions: [IconButton(tooltip: 'Account', icon: const Icon(Icons.person_outline), onPressed: () => Navigator.push(context, MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: const Text('Account')), body: SafeArea(child: AccountPage(() => unsent))))))], title: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(tabs[now].$2), Text('${me.company?['name']}', style: context.quiet.copyWith(fontSize: 12, fontWeight: FontWeight.w400))])),
      body: Column(children: [
        if (me.signedOut)
          Material(
            color: context.warning.withValues(alpha: .12),
            child: Padding(padding: const EdgeInsets.fromLTRB(16, 4, 8, 4), child: Row(children: [const Expanded(child: Text('You are signed out. What you do is kept on this phone.')), TextButton(onPressed: me.signInAgain, child: const Text('Sign in'))])),
          ),
        Expanded(child: IndexedStack(index: now, children: [for (final (i, t) in tabs.indexed) _Lazy(shown: i == now, child: t.$3)])),
      ]),
      bottomNavigationBar: DecoratedBox(
        decoration: BoxDecoration(border: Border(top: BorderSide(color: Theme.of(context).colorScheme.outlineVariant))),
        child: NavigationBar(selectedIndex: now, onDestinationSelected: (i) => setState(() => at = i), destinations: [for (final t in tabs) NavigationDestination(icon: Icon(t.$1), label: t.$2)]),
      ),
    );
  }
}

/// Builds a page when it is opened for the first time, and keeps it from then on.
class _Lazy extends StatefulWidget {
  const _Lazy({required this.shown, required this.child});
  final bool shown;
  final Widget child;
  @override
  State<_Lazy> createState() => _LazyState();
}

class _LazyState extends State<_Lazy> {
  late bool opened = widget.shown;
  @override
  void didUpdateWidget(_Lazy before) {
    super.didUpdateWidget(before);
    opened = opened || widget.shown;
  }

  @override
  Widget build(BuildContext context) => opened ? widget.child : const SizedBox();
}

class AccountPage extends StatelessWidget {
  const AccountPage(this.unsent, {super.key});
  final int Function() unsent;
  @override
  Widget build(BuildContext context) {
    final session = Signed.of(context);
    // While signing out this page is still there for a moment.
    if (session.me == null) return const SizedBox();
    final companies = (session.me!['companies'] as List).cast<Map>();
    return Page(reload: session.refresh, children: [
      Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text('${session.me!['name']}', style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600)), Text('${session.me!['email']}', style: context.quiet), Text(session.api.server!.authority, style: context.quiet)])),
      if (companies.length > 1)
        Panel(
          title: 'Company', padding: EdgeInsets.zero,
          child: Column(children: [
            for (final c in companies)
              ListTile(title: Text(c['name'] as String), trailing: c['id'] == session.me!['companyId'] ? Icon(Icons.check, color: Theme.of(context).colorScheme.primary) : null, selected: c['id'] == session.me!['companyId'],
                  onTap: c['id'] == session.me!['companyId'] ? null : () async {
                    try {
                      final back = Navigator.of(context);
                      await session.choose(c['id'] as String);
                      back.popUntil((r) => r.isFirst);
                    } on Exception catch (e) {
                      if (context.mounted) context.say('$e', bad: true);
                    }
                  })
          ]),
        ),
      Doing(
        label: 'Sign out', icon: Icons.logout, quiet: true,
        work: () async {
          final waiting = unsent();
          if (waiting > 0 && !await sure(context, 'Sign out now?', 'Some of your work was not sent yet. It stays on this phone, and goes out when you sign in here again.', 'Sign out')) return;
          if (!context.mounted) return;
          final back = Navigator.of(context);
          await session.signOut();
          back.popUntil((r) => r.isFirst);
        },
      ),
    ]);
  }
}
