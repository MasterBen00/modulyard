# Use the app from your own program

Make a key under Settings, API keys. It has the rights of the role you give it, and reaches records, files and the addresses of your own modules under `/api/m/`.

## JavaScript and TypeScript: `clients/web`

For Node, Deno, Bun and workers. It needs no other package. Copy the folder, or install it with `npm install ../my-app/clients/web`.

```ts
import { connect } from 'modulyard-client'
import type { RecordNames } from './names' // a copy of web/src/core/records/names.ts

const app = connect<RecordNames>({ url: 'https://app.example.com', key: process.env.MODULYARD_KEY! })
const contacts = app.records('contacts.contact')

const id = await contacts.add({ name: 'Ada', kind: 'PERSON' })
const { version } = await contacts.get(id)
await contacts.change(id, version, { jobTitle: 'Buyer' })
for await (const row of contacts.all({ filters: [{ field: 'customer', operator: 'is', value: true }] })) console.log(row.values.name)
```

`verify({ secret, body, headers })` tells whether a message to your program really comes from an automation of the app. Give it the text as it arrived, before it is read as JSON. Skip a message whose `X-Modulyard-Id` you already have.

## Dart and Flutter: `clients/flutter`

```yaml
dependencies:
  modulyard_client:
    path: ../my-app/clients/flutter
```

```dart
final app = Modulyard(Uri.parse('https://app.example.com'), key);
final id = await app.records('contacts.contact').add({'name': 'Ada', 'kind': 'PERSON'});
```

## Zapier: `clients/zapier`

An app definition for your own Zapier account: starts when a record is added or changed, finds, adds and changes records, and does steps such as Post. To put it there, get Zapier's own tool (`npm install -g zapier-platform-cli`), and in this folder run `npm install`, `zapier login`, `zapier register "My app"` and `zapier push`. Then invite your colleagues, or ask Zapier to publish it.

## n8n: `clients/n8n`

A community package with a node and a trigger. On your own n8n, run `npm pack` in this folder and install the file in n8n's folder for custom nodes, or publish it to npm under your own name and install it from n8n's settings.

## Make

Make builds its apps inside its own website, so there is no folder for it. Its modules "HTTP" and "Webhooks" are enough: send requests with the header `Authorization: Bearer <key>`. To hear about records, send `POST /api/hooks` with `{"type": "contacts.contact", "when": "CREATED", "address": "<address from Make>"}`. `when` is `CREATED`, `CHANGED` or `SAVED` for both. `DELETE /api/hooks/{id}` stops it.

A message to these addresses says only which record it is. The program reads the rest with its key, so it never gets more than the key may see. The app must be reachable from outside with https for Zapier and Make. We tested the packages against a stand-in, not in real accounts.

## Where the key may be

Never in a web page, and not in an app you give to many people: they could read it there. Let a server of your own hold it. For a shop or a site of your own design, use the [addresses made for that](../docs/guide/3-extend.md), which need no key.
