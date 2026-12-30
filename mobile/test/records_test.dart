import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:modulyard/core/api.dart';
import 'package:modulyard/core/session.dart';
import 'package:modulyard/core/ui.dart';
import 'package:modulyard/records/work_page.dart';

import 'fake.dart';

Map field(String name, String title, String kind, {bool required = false, bool list = true, String? link, List choices = const [], List lines = const [], String? start, Map? only}) =>
    {'name': name, 'title': title, 'kind': kind, 'required': required, 'readOnly': false, 'inList': list, 'choices': choices, 'linkTo': link, 'linkWhere': null, 'lines': lines, 'custom': false, 'start': start, 'only': only};

Map type(String key, String title, String many, List<Map> fields, {String name = 'name'}) =>
    {'key': key, 'title': title, 'pluralTitle': many, 'nameField': name, 'sort': name, 'fields': fields, 'canCreate': true, 'canEdit': true, 'canArchive': true};

void main() {
  late FakeServer server;

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(360, 740);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    server = FakeServer();
    var deal = <String, Object?>{'name': 'Big order', 'stageId': 's1', 'value': '1500.0000', 'contactId': 'c1', 'lines': <Map>[]};
    server.answers.addAll({
      'GET /api/auth/start': (_) => {'signedIn': true},
      'GET /api/auth/me': (_) => me(modules: ['crm', 'contacts', 'helpdesk']),
      'GET /api/company/modules': (_) => [
            {'key': 'crm', 'title': 'CRM'},
            {'key': 'contacts', 'title': 'Contacts'},
            {'key': 'helpdesk', 'title': 'Help desk'},
          ],
      'GET /api/records': (_) => [
            type('contacts.contact', 'Contact', 'Contacts', [field('name', 'Name', 'TEXT', required: true), field('phone', 'Phone', 'PHONE')]),
            type('crm.deal', 'Deal', 'Deals', [
              field('name', 'Name', 'TEXT', required: true),
              field('stageId', 'Stage', 'LINK', link: 'crm.stage'),
              field('value', 'Value', 'MONEY'),
              field('contactId', 'Customer', 'LINK', link: 'contacts.contact', required: true),
              for (var i = 1; i <= 8; i++) field('extra$i', 'Extra $i', 'TEXT', list: false),
              field('lines', 'Goods', 'LINES', lines: [field('text', 'What', 'TEXT'), field('quantity', 'Quantity', 'DECIMAL', start: '1')]),
            ]),
            type('helpdesk.ticket', 'Ticket', 'Tickets', [field('subject', 'Subject', 'TEXT'), field('state', 'State', 'CHOICE', choices: [{'value': 'OPEN', 'title': 'Open'}])], name: 'subject'),
          ],
      'POST /api/search': (b) => [
            {'type': 'crm.deal', 'typeTitle': 'Deal', 'id': 'd1', 'name': 'Big order'}
          ],
      'POST /api/records/crm.deal/find': (_) => {
            'total': 1,
            'rows': [
              {'id': 'd1', 'version': 3, 'archived': false, 'values': deal, 'labels': {'stageId': 'Offer', 'contactId': 'Harbour Trading'}}
            ]
          },
      'POST /api/records/crm.deal/groups': (_) => [
            {'value': 's1', 'label': 'Offer', 'count': 1},
            {'value': 's2', 'label': 'Won', 'count': 4},
          ],
      'GET /api/records/crm.deal/d1': (_) => {
            'lockReason': null,
            'actions': [
              {'key': 'remind', 'title': 'Remind me', 'confirm': false}
            ],
            'record': {'id': 'd1', 'version': 3, 'archived': false, 'values': deal, 'labels': {'stageId': 'Offer', 'contactId': 'Harbour Trading'}},
          },
      'POST /api/records/crm.deal/d1/actions/remind': (_) => null,
      'PUT /api/records/crm.deal/d1': (b) {
        deal = {...deal, ...(b['values'] as Map).cast()};
        return null;
      },
      'POST /api/records/crm.deal': (b) => (b['values'] ?? b)['contactId'] == null ? throw Problem('Look at the form.', 422, {'contactId': 'Choose a customer.'}) : {'id': 'd1'},
      'GET /api/records/contacts.contact/options': (_) => [
            {'id': 'c1', 'label': 'Harbour Trading'}
          ],
      for (final path in ['crm.deal/d1', 'helpdesk.ticket/t1']) ...{
        'GET /api/records/$path/linked': (_) => <Map>[],
        'GET /api/records/$path/comments': (_) => <Map>[],
        'POST /api/records/$path/comments': (_) => null,
      },
      'POST /api/records/helpdesk.ticket/find': (_) => {
            'total': 1,
            'rows': [
              {'id': 't1', 'version': 1, 'archived': false, 'values': {'subject': 'Lamp is broken', 'state': 'OPEN'}, 'labels': <String, String>{}}
            ]
          },
      'POST /api/records/helpdesk.ticket/groups': (_) => <Map>[],
      'GET /api/records/helpdesk.ticket/t1': (_) => {
            'lockReason': null, 'actions': <Map>[],
            'record': {'id': 't1', 'version': 1, 'archived': false, 'values': {'subject': 'Lamp is broken', 'state': 'OPEN'}, 'labels': <String, String>{}},
          },
      'GET /api/m/helpdesk/tickets/t1': (_) => {
            'messages': [
              {'id': 'm1', 'kind': 'CUSTOMER', 'name': 'Ann', 'email': null, 'text': 'It stays dark.', 'at': '2027-01-15T04:00:00Z'}
            ]
          },
      'GET /api/m/helpdesk/tickets/t1/handy': (_) => {'replies': <Map>[], 'articles': <Map>[]},
      'POST /api/m/helpdesk/tickets/t1/reply': (_) => <String, String>{},
      'POST /api/m/helpdesk/tickets/t1/note': (_) => null,
    });
    final session = Session(Api(send: server.send)..server = Uri.parse('http://localhost:8088/'), FakeVault(), temp());
    await session.refresh();
    await tester.pumpWidget(Signed(session: session, child: MaterialApp(theme: theme(Brightness.light), home: const Scaffold(body: WorkPage()))));
    await tester.pumpAndSettle();
  }

  Future<void> press(WidgetTester tester, Finder what) async {
    if (what.evaluate().isEmpty) await tester.scrollUntilVisible(what, 150, scrollable: find.descendant(of: find.byType(ListView).last, matching: find.byType(Scrollable)).first);
    await tester.ensureVisible(what);
    await tester.pumpAndSettle();
    await tester.tap(what);
    await tester.pumpAndSettle();
  }

  testWidgets('a deal is found, read and changed, and only the change is sent', (tester) async {
    await open(tester);
    await press(tester, find.text('CRM'));
    await press(tester, find.text('Deals'));
    expect(find.text('Offer · 1,500.00 · Harbour Trading'), findsOneWidget);
    await press(tester, find.text('Won (4)'));
    expect(server.bodies('POST /api/records/crm.deal/find').last['filters'], [
      {'field': 'stageId', 'operator': 'is', 'value': 's2'}
    ]);
    await press(tester, find.text('Big order'));
    await press(tester, find.text('Remind me'));
    expect(server.bodies('POST /api/records/crm.deal/d1/actions/remind'), hasLength(1));
    await press(tester, find.text('Change'));
    await tester.enterText(find.widgetWithText(TextField, 'Value'), '1,750.50');
    await press(tester, find.text('Save'));
    expect(server.bodies('PUT /api/records/crm.deal/d1').single, {'version': 3, 'values': {'value': '1750.50'}});
    expect(find.text('1,750.50'), findsOneWidget);
    await tester.pumpAndSettle(const Duration(seconds: 4));
  });

  testWidgets('a new deal starts short, says what is missing, and has lines', (tester) async {
    await open(tester);
    await press(tester, find.text('CRM'));
    await press(tester, find.text('Deals'));
    await press(tester, find.text('New'));
    expect(find.text('Extra 8'), findsNothing);
    await tester.enterText(find.widgetWithText(TextField, 'Name (required)'), 'Second');
    await press(tester, find.text('Save'));
    expect(find.text('Choose a customer.'), findsOneWidget);
    await press(tester, find.text('Customer (required)'));
    await press(tester, find.text('Harbour Trading').last);
    await press(tester, find.text('Add a line'));
    await tester.enterText(find.widgetWithText(TextField, 'What'), 'Chairs');
    await tester.pumpAndSettle();
    // Going back asks first, and staying keeps what was typed.
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await press(tester, find.text('Stay'));
    await press(tester, find.text('Save'));
    expect(server.bodies('POST /api/records/crm.deal').last, {
      'name': 'Second', 'contactId': 'c1',
      'lines': [
        {'text': 'Chairs', 'quantity': '1'}
      ]
    });
    await tester.pumpAndSettle(const Duration(seconds: 4));
  });

  testWidgets('a ticket is answered, and a note goes to colleagues only', (tester) async {
    await open(tester);
    await press(tester, find.text('Help desk'));
    await press(tester, find.text('Tickets'));
    await press(tester, find.text('Lamp is broken'));
    expect(find.text('It stays dark.'), findsOneWidget);
    await press(tester, find.widgetWithText(TextField, 'Answer to the customer'));
    await tester.enterText(find.widgetWithText(TextField, 'Answer to the customer'), 'A new one is on its way.');
    await press(tester, find.text('Send the answer'));
    expect(server.bodies('POST /api/m/helpdesk/tickets/t1/reply').single, {'text': 'A new one is on its way.', 'then': 'WAITING', 'after': 'm1', 'anyway': false});
    await tester.pumpAndSettle(const Duration(seconds: 4));
    await press(tester, find.text('Note'));
    await tester.enterText(find.widgetWithText(TextField, 'Note for colleagues'), 'Third one this week');
    await press(tester, find.text('Add the note'));
    expect(server.bodies('POST /api/m/helpdesk/tickets/t1/note').single, {'text': 'Third one this week'});
    await tester.pumpAndSettle(const Duration(seconds: 4));
  });

  testWidgets('searching everything opens what was found', (tester) async {
    await open(tester);
    await tester.enterText(find.byType(TextField), 'big');
    await tester.pumpAndSettle(const Duration(milliseconds: 500));
    await press(tester, find.text('Big order'));
    expect(find.text('Harbour Trading'), findsOneWidget);
  });
}
