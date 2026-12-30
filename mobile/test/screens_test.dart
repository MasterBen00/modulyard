import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:modulyard/core/api.dart';
import 'package:modulyard/core/session.dart';
import 'package:modulyard/main.dart';

import 'fake.dart';

void main() {
  late FakeServer server;
  Future<void> open(WidgetTester tester, {List<String> modules = const ['platform', 'hr', 'inventory', 'delivery'], double scale = 1}) async {
    tester.view.physicalSize = const Size(360, 740);
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    server = FakeServer();
    server.answers.addAll({
      'GET /api/auth/start': (_) => {'signedIn': false},
      'POST /api/auth/sign-in': (b) => b['password'] == 'right' ? {'needsTwoStep': false} : throw Problem('The email or password is wrong.', 422),
      'GET /api/auth/me': (_) => me(modules: modules),
      'GET /api/my-approvals': (_) => [
            {'id': 'a1', 'title': 'Purchase order PO-7', 'approver': 'Robin', 'state': 'WAITING', 'at': '2027-01-15T04:00:00Z', 'canDecide': true, 'recordType': 'purchasing.order', 'recordId': 'o1'}
          ],
      'GET /api/hr/team': (_) => {'people': <Map>[], 'waiting': <Map>[]},
      'GET /api/records': (_) => [
            {
              'key': 'purchasing.order', 'title': 'Purchase order',
              'fields': [
                {'name': 'total', 'title': 'Total', 'kind': 'MONEY'},
                {
                  'name': 'lines', 'title': 'Goods', 'kind': 'LINES',
                  'lines': [
                    {'name': 'itemId', 'title': 'Item', 'kind': 'LINK'},
                    {'name': 'quantity', 'title': 'Quantity', 'kind': 'DECIMAL'}
                  ]
                }
              ]
            }
          ],
      'GET /api/company/modules': (_) => [for (final m in modules) {'key': m, 'title': m == 'crm' ? 'CRM' : m}],
      'GET /api/records/purchasing.order/o1': (_) => {
            'record': {
              'labels': {},
              'values': {
                'total': '1250.5',
                'lines': [
                  {'itemId': 'x', 'itemIdLabel': 'Chair', 'quantity': '4.0000'}
                ]
              }
            }
          },
      'POST /api/approvals/a1': (_) => null,
      'GET /api/delivery/drive': (_) => drive(),
      'POST /api/delivery/drive/act': (_) => {'note': null},
      'GET /api/hr/me': (_) => {'id': 'e1', 'clockedInAt': null, 'balances': [{'name': 'Holiday', 'balance': '10'}]},
      'GET /api/hr/people/e1/time': (_) => {'days': <Map>[]},
      'POST /api/records/inventory.stock_count/find': (_) => {'rows': <Map>[]},
    });
    final session = Session(Api(send: server.send), FakeVault(), temp());
    await tester.pumpWidget(PhoneApp(session));
    await session.open();
    await tester.pumpAndSettle();
  }

  Future<void> signIn(WidgetTester tester) async {
    await tester.enterText(find.byType(TextField), 'localhost:8088');
    await tester.tap(find.text('Continue'));
    await tester.pumpAndSettle();
    await tester.enterText(find.widgetWithText(TextField, 'Email'), 'robin@example.test');
    await tester.enterText(find.widgetWithText(TextField, 'Password'), 'right');
    await tester.tap(find.widgetWithText(FilledButton, 'Sign in'));
    await tester.pumpAndSettle();
  }

  /// The clock of the app keeps running, so a test ends by taking the app away.
  Future<void> close(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pumpAndSettle();
  }

  testWidgets('someone signs in and approves an order after seeing all of it', (tester) async {
    await open(tester);
    await tester.enterText(find.byType(TextField), 'http://example.com');
    await tester.tap(find.text('Continue'));
    await tester.pumpAndSettle();
    expect(find.textContaining('starts with https'), findsOneWidget);
    await signIn(tester);
    await tester.tap(find.text('Approvals'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Purchase order PO-7'));
    await tester.pumpAndSettle();
    expect(find.text('1,250.50'), findsOneWidget);
    expect(find.text('Chair'), findsOneWidget);
    expect(find.text('Quantity: 4'), findsOneWidget);
    await tester.enterText(find.widgetWithText(TextField, 'Note'), 'Fine');
    await tester.tap(find.text('Approve'));
    await tester.pumpAndSettle();
    expect(server.bodies('POST /api/approvals/a1').single, {'approve': true, 'note': 'Fine'});
    expect(find.text('Approvals'), findsWidgets);
    await close(tester);
  });

  testWidgets('a driver works through a stop, also with large letters', (tester) async {
    await open(tester, scale: 1.6);
    await tester.ensureVisible(find.text('Continue'));
    await signIn(tester);
    await tester.tap(find.byIcon(Icons.local_shipping_outlined).last);
    await tester.pumpAndSettle();
    server.reachable = false;
    Future<void> press(String text) async {
      await tester.scrollUntilVisible(find.text(text), 120, scrollable: find.byType(Scrollable).last);
      await tester.ensureVisible(find.text(text));
      await tester.pumpAndSettle();
      await tester.tap(find.text(text));
      await tester.pumpAndSettle();
    }

    await press('Start the route');
    await press('I am here');
    await press('Delivered');
    await tester.ensureVisible(find.widgetWithText(FilledButton, 'Delivered'));
    await tester.tap(find.widgetWithText(FilledButton, 'Delivered'));
    await tester.pumpAndSettle();
    await tester.drag(find.byType(Scrollable).last, const Offset(0, 2000));
    await tester.pumpAndSettle();
    expect(find.textContaining('3 steps wait on this phone'), findsOneWidget);
    expect(find.text('1 of 2 done'), findsOneWidget);
    await close(tester);
  });

  testWidgets('people only see the parts their company uses', (tester) async {
    await open(tester, modules: ['platform']);
    await signIn(tester);
    expect(find.text('Deliveries'), findsNothing);
    expect(find.text('Time'), findsNothing);
    expect(find.byTooltip('Account'), findsOneWidget);
    await tester.tap(find.byTooltip('Account'));
    await tester.pumpAndSettle();
    server.answers['POST /api/auth/sign-out'] = (_) => null;
    await tester.tap(find.text('Sign out'));
    await tester.pumpAndSettle();
    expect(find.widgetWithText(FilledButton, 'Sign in'), findsOneWidget);
    await close(tester);
  });
}
