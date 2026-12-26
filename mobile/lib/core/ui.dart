import 'package:flutter/material.dart';

import 'api.dart';
import 'session.dart';

const _blue = Color(0xFF045EDE);

ThemeData theme(Brightness brightness) {
  final light = brightness == Brightness.light;
  final colors = ColorScheme.fromSeed(seedColor: _blue, brightness: brightness, dynamicSchemeVariant: DynamicSchemeVariant.fidelity).copyWith(
    primary: light ? _blue : const Color(0xFF6AA5FF), onPrimary: light ? Colors.white : const Color(0xFF00275F),
    surface: light ? Colors.white : const Color(0xFF151518), onSurface: light ? const Color(0xFF1B1B1F) : const Color(0xFFECECEF), onSurfaceVariant: light ? const Color(0xFF5B5D66) : const Color(0xFFA6A8B1),
    outlineVariant: light ? const Color(0xFFE3E4E8) : const Color(0xFF2D2E33), surfaceTint: Colors.transparent,
  );
  final shape = RoundedRectangleBorder(borderRadius: BorderRadius.circular(8));
  const size = Size(48, 52);
  const words = TextStyle(fontSize: 16, fontWeight: FontWeight.w600);
  return ThemeData(
    colorScheme: colors, scaffoldBackgroundColor: light ? const Color(0xFFF6F7F9) : const Color(0xFF0C0C0E),
    appBarTheme: AppBarTheme(backgroundColor: colors.surface, foregroundColor: colors.onSurface, elevation: 0, scrolledUnderElevation: 0, centerTitle: false, shape: Border(bottom: BorderSide(color: colors.outlineVariant)),
        titleTextStyle: TextStyle(fontSize: 18, fontWeight: FontWeight.w600, color: colors.onSurface)),
    navigationBarTheme: NavigationBarThemeData(backgroundColor: colors.surface, indicatorColor: colors.primary.withValues(alpha: .12), height: 68),
    filledButtonTheme: FilledButtonThemeData(style: FilledButton.styleFrom(minimumSize: size, shape: shape, textStyle: words)),
    outlinedButtonTheme: OutlinedButtonThemeData(style: OutlinedButton.styleFrom(minimumSize: size, shape: shape, textStyle: words, foregroundColor: colors.onSurface, side: BorderSide(color: colors.outline.withValues(alpha: .5)))),
    textButtonTheme: TextButtonThemeData(style: TextButton.styleFrom(minimumSize: const Size(48, 48))),
    inputDecorationTheme: InputDecorationTheme(filled: true, fillColor: colors.surface, border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)), errorMaxLines: 4, helperMaxLines: 3),
    dividerTheme: DividerThemeData(color: colors.outlineVariant, space: 1, thickness: 1),
    snackBarTheme: const SnackBarThemeData(behavior: SnackBarBehavior.floating),
  );
}

/// Gives every screen the person who signed in.
class Signed extends InheritedNotifier<Session> {
  const Signed({super.key, required Session session, required super.child}) : super(notifier: session);
  static Session of(BuildContext context) => context.dependOnInheritedWidgetOfExactType<Signed>()!.notifier!;
  static Session read(BuildContext context) => context.getInheritedWidgetOfExactType<Signed>()!.notifier!;
}

extension Quiet on BuildContext {
  TextStyle get quiet => TextStyle(color: Theme.of(this).colorScheme.onSurfaceVariant, fontSize: 14);
  TextStyle get bad => TextStyle(color: Theme.of(this).colorScheme.error, fontSize: 14);
  Color get good => Theme.of(this).brightness == Brightness.light ? const Color(0xFF157F3C) : const Color(0xFF5CD68A);
  Color get warning => Theme.of(this).brightness == Brightness.light ? const Color(0xFF9A5B00) : const Color(0xFFFFC266);
  void say(String text, {bool bad = false}) => ScaffoldMessenger.of(this)
    ..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(content: Text(text), backgroundColor: bad ? Theme.of(this).colorScheme.error : null, duration: Duration(seconds: bad ? 6 : 3)));
}

class Panel extends StatelessWidget {
  const Panel({super.key, required this.child, this.title, this.padding = const EdgeInsets.all(16), this.edge});
  final Widget child;
  final String? title;
  final EdgeInsets padding;
  final Color? edge;
  @override
  Widget build(BuildContext context) => Material(
        color: Theme.of(context).colorScheme.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10), side: BorderSide(color: edge ?? Theme.of(context).colorScheme.outlineVariant)),
        clipBehavior: Clip.antiAlias,
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
          if (title != null) ...[Padding(padding: const EdgeInsets.fromLTRB(16, 14, 16, 12), child: Semantics(header: true, child: Text(title!, style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16)))), const Divider()],
          Padding(padding: padding, child: child),
        ]),
      );
}

/// A page that can be pulled down to load again.
class Page extends StatelessWidget {
  const Page({super.key, required this.children, required this.reload});
  final List<Widget> children;
  final Future<void> Function() reload;
  @override
  Widget build(BuildContext context) => RefreshIndicator(
        onRefresh: reload,
        child: ListView(
          physics: const AlwaysScrollableScrollPhysics(), keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag, padding: const EdgeInsets.fromLTRB(16, 16, 16, 32),
          children: [for (final (i, c) in children.indexed) Padding(padding: EdgeInsets.only(top: i == 0 ? 0 : 14), child: Center(child: ConstrainedBox(constraints: const BoxConstraints(maxWidth: 640), child: SizedBox(width: double.infinity, child: c))))],
        ),
      );
}

class Nothing extends StatelessWidget {
  const Nothing(this.icon, this.title, this.text, {super.key, this.again});
  final IconData icon;
  final String title, text;
  final VoidCallback? again;
  @override
  Widget build(BuildContext context) => Panel(
        padding: const EdgeInsets.all(28),
        child: Column(children: [
          Icon(icon, size: 34, color: Theme.of(context).colorScheme.onSurfaceVariant),
          const SizedBox(height: 10),
          Text(title, textAlign: TextAlign.center, style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16)),
          const SizedBox(height: 4),
          Text(text, textAlign: TextAlign.center, style: context.quiet),
          if (again != null) ...[const SizedBox(height: 16), OutlinedButton(onPressed: again, child: const Text('Try again'))],
        ]),
      );
}

/// Loads something and shows it, a wait, or what went wrong.
class Loaded<T> extends StatefulWidget {
  const Loaded({super.key, required this.load, required this.show});
  final Future<T> Function() load;
  final List<Widget> Function(BuildContext context, T value, Future<void> Function() reload) show;
  @override
  State<Loaded<T>> createState() => _LoadedState<T>();
}

class _LoadedState<T> extends State<Loaded<T>> {
  T? value;
  Object? problem;
  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    try {
      final next = await widget.load();
      if (mounted) setState(() { value = next; problem = null; });
    } on Exception catch (e) {
      if (mounted) setState(() => problem = e);
    }
  }

  @override
  Widget build(BuildContext context) => Page(reload: load, children: [
        if (problem != null)
          if (value == null)
            Nothing(problem is Unreachable ? Icons.cloud_off_outlined : Icons.error_outline, problem is Unreachable ? 'No connection' : 'This did not work', '$problem', again: load)
          else
            Panel(edge: context.warning, child: Text('$problem You see what was loaded before.')),
        if (value == null && problem == null) const Padding(padding: EdgeInsets.all(48), child: Center(child: CircularProgressIndicator())),
        if (value != null) ...widget.show(context, value as T, load),
      ]);
}

/// A button that does something once at a time, and says what went wrong.
class Doing extends StatefulWidget {
  const Doing({super.key, required this.label, required this.work, this.icon, this.quiet = false, this.bad = false, this.enabled = true});
  final String label;
  final Future<void> Function() work;
  final IconData? icon;
  final bool quiet, bad, enabled;
  @override
  State<Doing> createState() => _DoingState();
}

class _DoingState extends State<Doing> {
  bool busy = false;
  Future<void> run() async {
    setState(() => busy = true);
    try {
      await widget.work();
    } on Exception catch (e) {
      if (mounted) context.say('$e', bad: true);
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final icon = busy ? const SizedBox.square(dimension: 18, child: CircularProgressIndicator(strokeWidth: 2)) : widget.icon == null ? null : Icon(widget.icon, size: 20);
    final press = busy || !widget.enabled ? null : run;
    final error = Theme.of(context).colorScheme.error;
    return widget.quiet
        ? OutlinedButton.icon(onPressed: press, icon: icon, label: Text(widget.label), style: widget.bad ? OutlinedButton.styleFrom(foregroundColor: error) : null)
        : FilledButton.icon(onPressed: press, icon: icon, label: Text(widget.label), style: widget.bad ? FilledButton.styleFrom(backgroundColor: error, foregroundColor: Theme.of(context).colorScheme.onError) : null);
  }
}

Future<bool> sure(BuildContext context, String title, String text, String yes, {String no = 'Not yet', bool bad = false}) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(title: Text(title), content: Text(text), actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(no)),
        FilledButton(onPressed: () => Navigator.pop(context, true), style: bad ? FilledButton.styleFrom(backgroundColor: Theme.of(context).colorScheme.error) : null, child: Text(yes)),
      ]),
    ) ??
    false;

/// A name and a value under each other.
class Line extends StatelessWidget {
  const Line(this.title, this.text, {super.key});
  final String title, text;
  @override
  Widget build(BuildContext context) => Padding(padding: const EdgeInsets.symmetric(vertical: 6), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(title, style: context.quiet.copyWith(fontSize: 13)), const SizedBox(height: 1), Text(text, style: const TextStyle(fontSize: 16))]));
}
