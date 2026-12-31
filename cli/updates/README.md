# What each version changes for apps

One file for each version that changes or warns about something your own modules may use, such as `0.2.0.mjs`:

```js
export default {
  // Shown before the upgrade.
  notes: ['Invoices can have several due dates.'],
  // Still works, and goes in a later version. The upgrade lists every place in your own modules.
  warnings: [{ find: /\bLedger\.book\(/, say: 'Use ledger.post(...). Ledger.book goes in 0.4.0.' }],
  // Columns of ours that got another name. `node dev.mjs check-update` then compares them under the new one.
  moved: { 'sales.order.note': 'remark' },
  // Changes your own modules by itself. It gets one file, and returns its new text.
  update: (text, path) => (path.endsWith('.java') ? text.replaceAll('oldName(', 'newName(') : text),
}
```

The rules are in `docs/guide/7-versions.md`.
