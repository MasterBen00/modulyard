import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart' hide Page;
import 'package:geolocator/geolocator.dart';
import 'package:url_launcher/url_launcher.dart';

import '../core/capture.dart';
import '../core/format.dart';
import '../core/ui.dart';
import 'driver.dart';
import 'stops.dart';

/// The route of a driver. It opens and works without a connection.
class DeliveriesPage extends StatefulWidget {
  const DeliveriesPage(this.driver, {super.key});
  final Driver driver;
  @override
  State<DeliveriesPage> createState() => _DeliveriesPageState();
}

class _DeliveriesPageState extends State<DeliveriesPage> with WidgetsBindingObserver {
  Driver get d => widget.driver;
  String picked = '', chosen = '', placeProblem = '';
  StreamSubscription<Position>? watching;
  bool asking = false;

  Future<void> checkVehicle(DriveRoute route) async {
    final found = await showDialog<Map<String, Object?>>(context: context, builder: (_) => _VehicleCheck(route));
    if (found != null) d.act('Vehicle check for ${route.number}', {'kind': 'CHECK', 'routeId': route.id, ...found});
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    d.addListener(follow);
    follow();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    d.removeListener(follow);
    stop();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => state == AppLifecycleState.resumed ? follow() : state == AppLifecycleState.paused ? stop() : null;

  void stop() {
    unawaited(watching?.cancel());
    watching = null;
  }

  /// Watches the place only while a route runs, only when the driver allowed it, and only while the app is open.
  Future<void> follow() async {
    if (d.drive?.shares != true || d.running == null) return stop();
    if (watching != null || asking) return;
    asking = true;
    try {
      var allowed = await Geolocator.checkPermission();
      if (allowed == LocationPermission.denied && placeProblem.isEmpty) allowed = await Geolocator.requestPermission();
      if (!mounted) return;
      if (allowed == LocationPermission.denied || allowed == LocationPermission.deniedForever) return setState(() => placeProblem = 'This phone does not allow the app to see where you are. Change it in the settings of the phone.');
      placeProblem = '';
      watching = Geolocator.getPositionStream(locationSettings: const LocationSettings(accuracy: LocationAccuracy.high, distanceFilter: 25)).listen(
        (p) => d.spot(p.latitude, p.longitude, p.accuracy, p.timestamp),
        onError: (Object _) {
          stop();
          if (mounted) setState(() => placeProblem = 'The phone cannot find where you are right now.');
        },
      );
    } on Exception {
      if (mounted) setState(() => placeProblem = 'The phone cannot find where you are right now.');
    } finally {
      asking = false;
    }
  }

  Future<void> cash() => Navigator.push<void>(context, MaterialPageRoute(builder: (_) => ListenableBuilder(listenable: d, builder: (_, _) => CashPage(d.drive!))));

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: d,
        builder: (context, _) {
          final format = Signed.read(context).format;
          final drive = d.drive;
          if (drive == null) {
            return Page(reload: d.refresh, children: [
              if (d.online && d.loadProblem.isEmpty) const Padding(padding: EdgeInsets.all(48), child: Center(child: CircularProgressIndicator())) else Nothing(Icons.cloud_off_outlined, 'Your route is not on this phone yet', d.loadProblem.isEmpty ? 'Open this page once while you have a connection.' : d.loadProblem, again: d.refresh)
            ]);
          }
          if (drive.me == null) return Page(reload: d.refresh, children: const [Nothing(Icons.local_shipping_outlined, 'You are not set up as a driver', 'Ask the office to choose you under Delivery, Drivers, in the field "Signs in as".')]);
          final routes = drive.sorted;
          final route = routes.where((r) => r.id == picked).firstOrNull ?? routes.firstOrNull;
          final open = route?.stops.where((s) => s.stop.open).toList() ?? [];
          // Someone who stands at a door goes on with that stop, whatever the order says.
          final current = open.where((s) => s.stop.id == chosen).firstOrNull ?? open.where((s) => s.stop.state == 'ARRIVED').firstOrNull ?? open.firstOrNull;
          final early = route != null && route.date.compareTo(drive.today) > 0;
          return Page(reload: d.refresh, children: [
            Row(children: [
              Icon(!d.online ? Icons.cloud_off_outlined : d.waiting > 0 ? Icons.cloud_upload_outlined : Icons.cloud_done_outlined, size: 20, color: d.online ? Theme.of(context).colorScheme.onSurfaceVariant : context.warning),
              const SizedBox(width: 8),
              Expanded(child: Text(!d.online ? 'No connection. ${d.waiting == 0 ? 'You can go on working.' : '${count(d.waiting, 'step waits', 'steps wait')} on this phone.'}' : d.waiting > 0 ? 'Sending ${count(d.waiting, 'step')}' : 'Up to date', style: context.quiet)),
              if (drive.purse != null) TextButton.icon(onPressed: cash, icon: const Icon(Icons.payments_outlined, size: 20), label: Text('${drive.currency} ${format.money(drive.purse!['held'])}')),
            ]),
            if (d.refused.isNotEmpty) _Refused(d, format),
            if (routes.length > 1) SingleChildScrollView(scrollDirection: Axis.horizontal, child: Row(spacing: 8, children: [for (final r in routes) ChoiceChip(label: Text('${r.number}, ${r.date == drive.today ? 'today' : format.date(r.date)}'), selected: r.id == route!.id, onSelected: (_) => setState(() => picked = r.id))])),
            if (route == null)
              const Nothing(Icons.free_breakfast_outlined, 'Nothing planned for you', 'New work shows up here by itself.')
            else ...[
              Panel(
                child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                  Row(children: [
                    Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(route.date == drive.today ? 'Today' : format.date(route.date), style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600)), Text('${route.number} · ${route.vehicle ?? 'No vehicle'}', style: context.quiet)])),
                    Text('${route.stops.length - open.length} of ${route.stops.length} done', style: context.quiet),
                  ]),
                  const SizedBox(height: 12),
                  ClipRRect(borderRadius: BorderRadius.circular(4), child: LinearProgressIndicator(minHeight: 6, value: route.stops.isEmpty ? 0 : (route.stops.length - open.length) / route.stops.length)),
                  if (route.state == 'PLANNED') ...[
                    const SizedBox(height: 12),
                    Text('Leave at ${route.startTime} with ${count(route.stops.fold(0, (n, s) => n + s.stop.parcels), 'parcel')}. About ${format.number(route.km)} km in straight lines, back around ${format.clock(route.end)}.'),
                    if (early) Padding(padding: const EdgeInsets.only(top: 8), child: Text('You can start on ${format.date(route.date)}.', style: context.quiet)),
                    if (route.acceptedAt == null) Padding(padding: const EdgeInsets.only(top: 12), child: OutlinedButton(onPressed: () => d.act('Accept ${route.number}', {'kind': 'ACCEPT', 'routeId': route.id}), child: const Text('Accept this route'))),
                    if (!early && route.toCheck.isNotEmpty)
                      Padding(padding: const EdgeInsets.only(top: 10), child: FilledButton.icon(onPressed: () => checkVehicle(route), icon: const Icon(Icons.fact_check_outlined), label: const Text('Check the vehicle')))
                    else if (!early) Padding(padding: const EdgeInsets.only(top: 10), child: FilledButton.icon(onPressed: open.isEmpty ? null : () => d.act('Start ${route.number}', {'kind': 'START', 'routeId': route.id}), icon: const Icon(Icons.play_arrow), label: const Text('Start the route'))),
                  ] else if (route.state == 'RUNNING') ...[
                    const SizedBox(height: 12),
                    OutlinedButton.icon(
                      onPressed: () async {
                        final text = open.isEmpty ? 'Parcels that you could not deliver are at the depot from now on.' : '${count(open.length, 'stop is', 'stops are')} not done. They go back to the office, and so do the parcels.';
                        if (await sure(context, 'Finish the route?', text, 'Yes, finish it')) d.act('Finish ${route.number}', {'kind': 'END', 'routeId': route.id});
                      },
                      icon: const Icon(Icons.flag_outlined), label: const Text('I am back at the depot'),
                    ),
                  ] else
                    Padding(padding: const EdgeInsets.only(top: 12), child: Row(children: [Icon(Icons.check_circle_outline, color: context.good, size: 20), const SizedBox(width: 8), const Expanded(child: Text('This route is finished. Thank you.'))])),
                ]),
              ),
              if (current != null) StopCard(d, current, running: route.state == 'RUNNING', place: route.stops.indexWhere((s) => s.stop.id == current.stop.id) + 1),
              if (route.stops.isNotEmpty)
                Panel(
                  title: 'All stops', padding: EdgeInsets.zero,
                  child: Column(children: [
                    for (final (i, s) in route.stops.indexed) ...[
                      if (i > 0) const Divider(),
                      ListTile(
                        selected: s.stop.id == current?.stop.id, selectedTileColor: Theme.of(context).colorScheme.primary.withValues(alpha: .07), selectedColor: Theme.of(context).colorScheme.onSurface,
                        leading: CircleAvatar(
                            radius: 15, backgroundColor: Theme.of(context).colorScheme.outlineVariant, foregroundColor: Theme.of(context).colorScheme.onSurface,
                            child: s.stop.state == 'DONE' ? Icon(Icons.check, size: 18, color: context.good, semanticLabel: 'Done') : s.stop.state == 'FAILED' ? Icon(Icons.close, size: 18, color: Theme.of(context).colorScheme.error, semanticLabel: 'Did not work') : Text('${i + 1}', style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
                        title: Text(s.stop.recipient, maxLines: 1, overflow: TextOverflow.ellipsis),
                        subtitle: Text(s.stop.state == 'FAILED' ? s.failedBecause ?? '' : s.stop.address, maxLines: 1, overflow: TextOverflow.ellipsis, style: context.quiet), trailing: Text(format.clock(s.stop.finishedAt ?? s.stop.eta), style: context.quiet),
                        onTap: s.stop.open ? () => setState(() => chosen = s.stop.id) : null,
                      ),
                    ],
                  ]),
                ),
            ],
            Panel(
              title: 'Your place',
              child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                SwitchListTile(
                  contentPadding: EdgeInsets.zero, title: const Text('Let the office see where I am during a route'), value: drive.shares,
                  onChanged: !d.online ? null : (on) async {
                    try {
                      await d.share(on);
                    } on Exception catch (e) {
                      if (context.mounted) context.say('$e', bad: true);
                    }
                  },
                ),
                Text('Only you decide this. It works only while a route is running and this app is open, never before or after. The places are deleted after ${count(drive.locationDays, 'day')}. Customers never see them.', style: context.quiet),
                if (placeProblem.isNotEmpty && drive.shares) Padding(padding: const EdgeInsets.only(top: 8), child: Text(placeProblem, style: TextStyle(color: context.warning))),
              ]),
            ),
            if (d.knownAt != null) Text('Newest route from ${format.moment(d.knownAt)}.', style: context.quiet),
          ]);
        },
      );
}

class _Refused extends StatelessWidget {
  const _Refused(this.d, this.format);
  final Driver d;
  final Format format;
  @override
  Widget build(BuildContext context) => Panel(
        title: 'The office did not get this', edge: Theme.of(context).colorScheme.error,
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          for (final u in d.refused) ...[
            Text('${u.title}, ${format.clock(u.act['at'] as String)}', style: const TextStyle(fontWeight: FontWeight.w600)),
            Text(u.problem!, style: context.quiet),
            const SizedBox(height: 8),
            Row(spacing: 8, children: [
              Expanded(child: OutlinedButton(onPressed: () => d.again(u), child: const Text('Send again'))),
              Expanded(
                child: TextButton(
                    onPressed: () async {
                      if (await sure(context, 'Remove this?', '${u.title} was not saved in the office. If you remove it, its photos and signature are gone too. Call the office first.', 'Remove it', no: 'Keep it', bad: true)) d.drop(u);
                    },
                    child: const Text('Remove')),
              ),
            ]),
            const SizedBox(height: 12),
          ],
        ]),
      );
}

/// One stop with everything a driver needs at the door, in big buttons.
class StopCard extends StatelessWidget {
  const StopCard(this.d, this.stop, {super.key, required this.running, required this.place});
  final Driver d;
  final DriveStop stop;
  final bool running;
  final int place;

  Future<void> go(BuildContext context) async {
    var app = d.mapApp;
    if (app.isEmpty) {
      app = await showModalBottomSheet<String>(
            context: context,
            builder: (context) => SafeArea(child: Column(mainAxisSize: MainAxisSize.min, children: [
              const Padding(padding: EdgeInsets.fromLTRB(20, 20, 20, 4), child: Text('Which map do you use?', style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600))),
              Padding(padding: const EdgeInsets.fromLTRB(20, 0, 20, 8), child: Text('The address goes to the map you choose, only when you tap it.', style: context.quiet)),
              for (final m in mapApps.entries) ListTile(leading: const Icon(Icons.map_outlined), title: Text(m.value), onTap: () => Navigator.pop(context, m.key)),
            ])),
          ) ??
          '';
      if (app.isEmpty) return;
      d.chooseMap(app);
    }
    if (!await launchUrl(mapLink(app, stop.stop), mode: LaunchMode.externalApplication).catchError((_) => false)) {
      d.chooseMap('');
      if (context.mounted) context.say('This phone could not open that map. Choose another one.', bad: true);
    }
  }

  Future<void> open(BuildContext context, Widget page) => Navigator.push<void>(context, MaterialPageRoute(fullscreenDialog: true, builder: (_) => page));

  @override
  Widget build(BuildContext context) {
    final s = stop.stop;
    final format = Signed.read(context).format;
    return Panel(
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Text(['Stop $place', 'around ${format.clock(s.eta)}', if (s.window.isNotEmpty) s.window].join(' · '), style: context.quiet),
        const SizedBox(height: 4),
        Text(s.recipient, style: const TextStyle(fontSize: 21, fontWeight: FontWeight.w600)),
        Text(s.address, style: const TextStyle(fontSize: 16)),
        const SizedBox(height: 6),
        Text('${switch (s.kind) { 'COLLECT' => 'Collect: ', 'TRANSFER' => 'Move: ', _ => '' }}${count(s.parcels, 'parcel')}${s.weight == null ? '' : ', ${format.number(s.weight)} kg'} · ${s.number}', style: context.quiet),
        if (double.parse(s.cashDue) > 0) Padding(padding: const EdgeInsets.only(top: 12), child: Row(children: [const Icon(Icons.payments_outlined), const SizedBox(width: 8), Expanded(child: Text('Collect ${d.drive!.currency} ${format.money(s.cashDue)}', style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600)))])),
        if (stop.instructions case final String text when text.isNotEmpty) Padding(padding: const EdgeInsets.only(top: 12), child: Text(text)),
        if (stop.goods case final String text when text.isNotEmpty) ExpansionTile(tilePadding: EdgeInsets.zero, shape: const Border(), title: Text('What is inside', style: context.quiet), children: [Align(alignment: Alignment.centerLeft, child: Text(text))]),
        const SizedBox(height: 14),
        Row(spacing: 8, children: [
          Expanded(child: stop.phone == null ? Center(child: Text('No phone number', style: context.quiet)) : OutlinedButton.icon(onPressed: () => launchUrl(Uri(scheme: 'tel', path: stop.phone!.replaceAll(RegExp('[^+0-9]'), ''))), icon: const Icon(Icons.call_outlined), label: const Text('Call'))),
          Expanded(child: OutlinedButton.icon(onPressed: () => go(context), icon: const Icon(Icons.navigation_outlined), label: const Text('Navigate'))),
        ]),
        if (running) ...[
          const SizedBox(height: 10),
          if (s.state == 'OPEN')
            FilledButton.icon(onPressed: () => d.act('Arrived: ${s.recipient}', {'kind': 'ARRIVE', 'stopId': s.id}), icon: const Icon(Icons.place_outlined), label: const Text('I am here'))
          else
            Row(spacing: 8, children: [
              Expanded(child: OutlinedButton(onPressed: () => open(context, FailPage(d, stop)), child: const Text('Did not work'))),
              Expanded(child: FilledButton(onPressed: () => open(context, FinishPage(d, stop)), child: Text(s.kind == 'COLLECT' ? 'Collected' : 'Delivered'))),
            ]),
        ],
      ]),
    );
  }
}

Map _here(Driver d) => d.here == null ? const {} : {'lat': d.here!.lat.toStringAsFixed(6), 'lng': d.here!.lng.toStringAsFixed(6)};

/// Finishing a stop at the door: money, proof, done.
class FinishPage extends StatefulWidget {
  const FinishPage(this.d, this.stop, {super.key});
  final Driver d;
  final DriveStop stop;
  @override
  State<FinishPage> createState() => _FinishPageState();
}

class _FinishPageState extends State<FinishPage> {
  late final due = double.parse(widget.stop.stop.cashDue) > 0;
  late final cash = TextEditingController(text: due ? widget.stop.stop.cashDue : '');
  final by = TextEditingController(), note = TextEditingController(), code = TextEditingController();
  final photos = <String>[], scanned = <String>{};
  String? signature;
  Map<String, String> problems = {};
  bool wants(String kind) => widget.stop.proof == kind || widget.stop.proof == 'ANY';

  @override
  void dispose() {
    for (final c in [cash, by, note, code]) {
      c.dispose();
    }
    super.dispose();
  }

  bool scan(String text) {
    final found = widget.stop.barcodes.where((b) => b.toUpperCase() == text.toUpperCase()).firstOrNull;
    setState(() {
      problems = found == null ? {'barcodes': '$text is not a parcel of this stop.'} : {};
      if (found != null) scanned.add(found);
    });
    return found == null;
  }

  Future<void> photo() async {
    try {
      final data = await takePhoto();
      if (data != null && mounted) setState(() => photos.add(data));
    } on Exception {
      if (mounted) setState(() => problems = {'photos': 'The camera is not available. Allow it in the settings of this phone.'});
    }
  }

  void finish() {
    final s = widget.stop.stop;
    final found = missing(widget.stop, cash: cash.text, note: note.text, code: code.text.trim(), photos: photos.length, signature: signature != null, scanned: scanned.length, money: Signed.read(context).format.money);
    setState(() => problems = found);
    if (found.isNotEmpty) return;
    String? text(TextEditingController c) => c.text.trim().isEmpty ? null : c.text.trim();
    try {
      widget.d.act('${_title(s.kind)}: ${s.recipient}', {
        'kind': 'DONE', 'stopId': s.id, 'receivedBy': text(by), 'note': text(note), 'cash': due ? typedNumber(cash.text) : null, 'code': text(code), 'barcodes': scanned.toList(), 'photos': photos, 'signature': signature, ..._here(widget.d),
      });
      Navigator.pop(context);
    } on Exception {
      setState(() => problems = {'all': 'This phone could not save it. Free some space, then try again.'});
    }
  }

  static String _title(String kind) => switch (kind) { 'COLLECT' => 'Collect', 'TRANSFER' => 'Hand over', _ => 'Deliver' };

  @override
  Widget build(BuildContext context) {
    final stop = widget.stop, s = stop.stop;
    final format = Signed.read(context).format;
    Widget? wrong(String name) => problems[name] == null ? null : Semantics(liveRegion: true, child: Text(problems[name]!, style: context.bad));
    return Scaffold(
      appBar: AppBar(title: Text('${_title(s.kind)}: ${s.recipient}')),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 16, children: [
            if (due) TextField(controller: cash, keyboardType: const TextInputType.numberWithOptions(decimal: true), style: const TextStyle(fontSize: 20), decoration: InputDecoration(labelText: 'Cash collected, ${widget.d.drive!.currency}', helperText: '${format.money(s.cashDue)} is due.', errorText: problems['cash'])),
            if (stop.proof == 'ANY') Text("One of these is enough: a photo, a signature, the customer's code, or a scan of every parcel.", style: context.quiet),
            if (wants('PHOTO')) ...[
              if (photos.isNotEmpty)
                Wrap(spacing: 10, runSpacing: 10, children: [
                  for (final (i, p) in photos.indexed)
                    Stack(children: [
                      ClipRRect(borderRadius: BorderRadius.circular(8), child: Image.memory(base64Decode(p), width: 100, height: 100, fit: BoxFit.cover, gaplessPlayback: true, semanticLabel: 'Photo ${i + 1} of the delivery')),
                      Positioned(right: 0, top: 0, child: IconButton.filled(tooltip: 'Remove photo', iconSize: 16, constraints: const BoxConstraints.tightFor(width: 34, height: 34), onPressed: () => setState(() => photos.removeAt(i)), icon: const Icon(Icons.close))),
                    ])
                ]),
              if (photos.length < 5) OutlinedButton.icon(onPressed: photo, icon: const Icon(Icons.photo_camera_outlined), label: Text(photos.isEmpty ? 'Take a photo' : 'Another photo')),
              ?wrong('photos'),
            ],
            if (wants('SIGNATURE')) ...[const Text('Signature', style: TextStyle(fontWeight: FontWeight.w500)), SignaturePad(onChange: (png) => signature = png), ?wrong('signature')],
            if (wants('CODE')) TextField(controller: code, keyboardType: TextInputType.number, maxLength: 4, decoration: InputDecoration(labelText: 'Code of the customer', helperText: '4 numbers from our message.', errorText: problems['code'], counterText: '')),
            if (wants('BARCODE')) ...[Text('Parcels scanned: ${scanned.length} of ${stop.barcodes.length}', style: const TextStyle(fontWeight: FontWeight.w500)), ScanBox(onScan: scan, label: 'Code of the parcel'), ?wrong('barcodes')],
            ?wrong('proof'),
            TextField(controller: by, maxLength: 200, decoration: const InputDecoration(labelText: 'Received by', counterText: '')),
            TextField(controller: note, minLines: 2, maxLines: 4, maxLength: 1000, decoration: InputDecoration(labelText: 'Note', counterText: '', errorText: problems['note'])),
            ?wrong('all'),
            FilledButton.icon(onPressed: finish, icon: const Icon(Icons.check), label: Text(s.kind == 'COLLECT' ? 'Collected' : 'Delivered')),
          ]),
        ),
      ),
    );
  }
}

/// A stop that did not work, and why.
class FailPage extends StatefulWidget {
  const FailPage(this.d, this.stop, {super.key});
  final Driver d;
  final DriveStop stop;
  @override
  State<FailPage> createState() => _FailPageState();
}

class _FailPageState extends State<FailPage> {
  final note = TextEditingController();
  String? reason, photo;
  String problem = '';
  @override
  void dispose() {
    note.dispose();
    super.dispose();
  }

  void save() {
    if (reason == null) return setState(() => problem = 'Choose why it did not work.');
    final s = widget.stop.stop;
    try {
      widget.d.act('Did not work: ${s.recipient}', {'kind': 'FAILED', 'stopId': s.id, 'reasonId': reason, 'note': note.text.trim().isEmpty ? null : note.text.trim(), 'photos': [?photo], ..._here(widget.d)});
      Navigator.pop(context);
    } on Exception {
      setState(() => problem = 'This phone could not save it. Free some space, then try again.');
    }
  }

  @override
  Widget build(BuildContext context) {
    final reasons = widget.d.drive!.reasons;
    return Scaffold(
      appBar: AppBar(title: Text('Did not work: ${widget.stop.stop.recipient}')),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 16, children: [
            Panel(
              title: 'Why?', padding: EdgeInsets.zero,
              child: reasons.isEmpty
                  ? Padding(padding: const EdgeInsets.all(16), child: Text('The office has not written down any reasons yet. Call them, please.', style: context.quiet))
                  : RadioGroup<String>(groupValue: reason, onChanged: (r) => setState(() { reason = r; problem = ''; }), child: Column(children: [for (final r in reasons) RadioListTile(value: r['id'] as String, title: Text(r['name'] as String))])),
            ),
            TextField(controller: note, minLines: 2, maxLines: 4, maxLength: 1000, decoration: const InputDecoration(labelText: 'Note for the office', counterText: '')),
            OutlinedButton.icon(
                onPressed: () async {
                  try {
                    final data = await takePhoto();
                    if (data != null && mounted) setState(() => photo = data);
                  } on Exception {
                    if (mounted) setState(() => problem = 'The camera is not available. Allow it in the settings of this phone.');
                  }
                },
                icon: Icon(photo == null ? Icons.photo_camera_outlined : Icons.check), label: Text(photo == null ? 'Take a photo' : 'Photo added. Take it again')),
            if (problem.isNotEmpty) Semantics(liveRegion: true, child: Text(problem, style: context.bad)),
            FilledButton(onPressed: save, style: FilledButton.styleFrom(backgroundColor: Theme.of(context).colorScheme.error, foregroundColor: Theme.of(context).colorScheme.onError), child: const Text('Save')),
          ]),
        ),
      ),
    );
  }
}

class CashPage extends StatelessWidget {
  const CashPage(this.drive, {super.key});
  final Drive drive;
  @override
  Widget build(BuildContext context) {
    final format = Signed.read(context).format;
    return Scaffold(
      appBar: AppBar(title: const Text('Your cash')),
      body: ListView(padding: const EdgeInsets.all(16), children: [
        Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text('Cash you have now', style: context.quiet), Text('${drive.currency} ${format.money(drive.purse!['held'])}', style: const TextStyle(fontSize: 30, fontWeight: FontWeight.w600)), Text('Give it to the office. They write it down, and it goes off this amount.', style: context.quiet)])),
        const SizedBox(height: 14),
        Panel(
          title: 'Lately', padding: EdgeInsets.zero,
          child: drive.cash.isEmpty
              ? Padding(padding: const EdgeInsets.all(16), child: Text('Nothing yet.', style: context.quiet))
              : Column(children: [
                  for (final (i, c) in drive.cash.indexed) ...[
                    if (i > 0) const Divider(),
                    ListTile(title: Text(c['kind'] == 'COLLECTED' ? '${c['jobNumber'] ?? 'Collected'}' : 'Given to the office'), subtitle: Text(format.moment(c['at'] as String?), style: context.quiet), trailing: Text(format.money(c['amount']), style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600)))
                  ],
                ]),
        ),
      ]),
    );
  }
}

/// Every point needs an answer, so nobody passes the check without looking.
class _VehicleCheck extends StatefulWidget {
  const _VehicleCheck(this.route);
  final DriveRoute route;
  @override
  State<_VehicleCheck> createState() => _VehicleCheckState();
}

class _VehicleCheckState extends State<_VehicleCheck> {
  final fine = <String, bool>{};
  final note = TextEditingController();

  @override
  void dispose() {
    note.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final points = widget.route.toCheck;
    return AlertDialog(
      title: Text('Check ${widget.route.vehicle ?? 'the vehicle'}'),
      content: SingleChildScrollView(
        child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          for (final p in points) ...[
            Text(p, style: const TextStyle(fontWeight: FontWeight.w600)),
            Padding(
              padding: const EdgeInsets.only(top: 6, bottom: 12),
              child: SegmentedButton<bool>(
                emptySelectionAllowed: true,
                segments: const [ButtonSegment(value: true, label: Text('Fine')), ButtonSegment(value: false, label: Text('Not fine'))],
                selected: {?fine[p]},
                onSelectionChanged: (s) => setState(() => s.isEmpty ? fine.remove(p) : fine[p] = s.first),
              ),
            ),
          ],
          TextField(controller: note, maxLength: 1000, minLines: 2, maxLines: 4, decoration: const InputDecoration(labelText: 'Something else that is wrong')),
          if (fine.containsValue(false)) const Text('The office hears of this. Call them before you leave if it is not safe.'),
        ]),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: const Text('Not yet')),
        FilledButton(
          onPressed: points.any((p) => !fine.containsKey(p)) ? null : () => Navigator.pop(context, {'wrong': [for (final p in points) if (fine[p] == false) p], 'note': note.text.trim().isEmpty ? null : note.text.trim()}),
          child: const Text('Save the check'),
        ),
      ],
    );
  }
}
