import 'dart:async';
import 'dart:io';

import 'package:flutter/material.dart' hide Page;
import 'package:path_provider/path_provider.dart';

import 'core/api.dart';
import 'core/session.dart';
import 'core/ui.dart';
import 'home.dart';
import 'sign_in.dart';

const appName = 'Modulyard';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final folder = await getApplicationSupportDirectory();
  final session = Session(Api(), PhoneVault(), Directory('${folder.path}/modulyard'));
  runApp(PhoneApp(session));
  unawaited(session.open());
}

class PhoneApp extends StatelessWidget {
  const PhoneApp(this.session, {super.key});
  final Session session;
  @override
  Widget build(BuildContext context) => Signed(
        session: session,
        child: MaterialApp(title: appName, debugShowCheckedModeBanner: false, theme: theme(Brightness.light), darkTheme: theme(Brightness.dark), home: const _Start()),
      );
}

class _Start extends StatelessWidget {
  const _Start();
  @override
  Widget build(BuildContext context) {
    final session = Signed.of(context);
    return switch (session.phase) {
      Phase.loading => const Scaffold(body: Center(child: CircularProgressIndicator())),
      // Another person or company starts with a fresh screen.
      Phase.ready => Home(key: ValueKey('${session.me!['companyId']} ${session.me!['userId']}')),
      _ => const SignInPage(),
    };
  }
}
