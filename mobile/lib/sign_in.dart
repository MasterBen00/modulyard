import 'package:flutter/material.dart' hide Page;

import 'core/session.dart';
import 'core/ui.dart';

/// Everything before the app itself: the address, the sign-in, the second step and the company.
class SignInPage extends StatefulWidget {
  const SignInPage({super.key});
  @override
  State<SignInPage> createState() => _SignInPageState();
}

class _SignInPageState extends State<SignInPage> {
  final server = TextEditingController(), email = TextEditingController(), password = TextEditingController(), code = TextEditingController();
  String problem = '';
  bool busy = false, shown = false;

  @override
  void dispose() {
    for (final c in [server, email, password, code]) {
      c.dispose();
    }
    super.dispose();
  }

  Future<void> run(Future<void> Function() work) async {
    if (busy) return;
    setState(() { busy = true; problem = ''; });
    try {
      await work();
      password.clear();
      code.clear();
    } on FormatException catch (e) {
      problem = e.message;
    } on Exception catch (e) {
      problem = '$e';
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final session = Signed.of(context);
    final (title, text, fields, button, work) = switch (session.phase) {
      Phase.server => ('Where is your company?', 'Enter the address you open in the browser.', <Widget>[
          TextField(controller: server, autofocus: true, keyboardType: TextInputType.url, autocorrect: false, decoration: const InputDecoration(labelText: 'Address', hintText: 'app.example.com'), onSubmitted: (_) => run(() => session.useServer(server.text)))
        ], 'Continue', () => session.useServer(server.text)),
      Phase.code => ('Second step', 'Enter the code from your authenticator app, or one of your backup codes.', <Widget>[
          TextField(controller: code, autofocus: true, autocorrect: false, autofillHints: const [AutofillHints.oneTimeCode], decoration: const InputDecoration(labelText: 'Code'), onSubmitted: (_) => run(() => session.sendCode(code.text)))
        ], 'Continue', () => session.sendCode(code.text)),
      _ => ('Sign in', session.api.server?.authority ?? '', <Widget>[
          TextField(controller: email, keyboardType: TextInputType.emailAddress, autocorrect: false, autofillHints: const [AutofillHints.username], textInputAction: TextInputAction.next, decoration: const InputDecoration(labelText: 'Email')),
          TextField(
              controller: password, obscureText: !shown, autocorrect: false, enableSuggestions: false, autofillHints: const [AutofillHints.password], onSubmitted: (_) => run(() => session.signIn(email.text, password.text)),
              decoration: InputDecoration(labelText: 'Password', suffixIcon: IconButton(tooltip: shown ? 'Hide password' : 'Show password', icon: Icon(shown ? Icons.visibility_off_outlined : Icons.visibility_outlined), onPressed: () => setState(() => shown = !shown)))),
        ], 'Sign in', () => session.signIn(email.text, password.text)),
    };
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 420),
              child: AutofillGroup(
                child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 14, children: [
                  Align(alignment: Alignment.centerLeft, child: ClipRRect(borderRadius: BorderRadius.circular(12), child: Image.asset('assets/logo.png', width: 52, height: 52, excludeFromSemantics: true))),
                  Semantics(header: true, child: Text(title, style: const TextStyle(fontSize: 26, fontWeight: FontWeight.w700))),
                  Text(text, style: context.quiet),
                  if (session.phase == Phase.company)
                    for (final c in (session.me!['companies'] as List).cast<Map>()) OutlinedButton(onPressed: busy ? null : () => run(() => session.choose(c['id'] as String)), child: Text(c['name'] as String))
                  else ...[...fields, if (problem.isNotEmpty) Semantics(liveRegion: true, child: Text(problem, style: context.bad)), FilledButton(onPressed: busy ? null : () => run(work), child: Text(busy ? 'One moment' : button))],
                  if (session.phase == Phase.signIn) TextButton(onPressed: busy ? null : session.otherServer, child: const Text('Use another address')),
                  if (session.phase == Phase.code) TextButton(onPressed: busy ? null : session.signInAgain, child: const Text('Back')),
                ]),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
