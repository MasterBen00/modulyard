# Versions, and what you can count on

A version is three numbers, such as `1.4.2`.

| It changes | What it means for your app |
|---|---|
| the last: `1.4.3` | Only repairs. Nothing you use changes |
| the middle: `1.5.0` | Something new. What you use still works, though it may warn you |
| the first: `2.0.0` | What was warned about is gone. Upgrade from the last `1.x` first |

Before `1.0.0`, the middle number may also remove things, after at least one version with a warning.

## What this promise covers

- Java types directly in a module's package, such as `com.modulyard.accounting.Ledger`. **Not** what is in `internal`: our own build stops you from using it.
- Addresses under `/api/records`, `/api/files`, `/api/search`, `/api/m/` and `/s/<address>/api`, with the names in their answers. New names can come at any time, so ignore those you do not know.
- Keys of record types, fields, permissions, reports and events, and what connections send.
- In the web app, what the menu Developer shows, and `core/api`, `core/format`, `core/session` and `core/records`.
- Tables: read and link to them, never write to them. A migration that has run is never changed.

## How updates are tested

For every change, a computer makes apps from the first and from the latest release, with all modules, sample data, a module of their own and a change in our code. It updates them, and then compares every column of every table with what was there before. After that it opens every kind of record and lets the work in the background finish.

This does not know your own changes. So make a backup first, and run your own tests after the update.

## Before something goes

1. It gets `@Deprecated(since = "…", forRemoval = true)` in Java or `@deprecated` in the web app, with what to use instead. Your build shows it.
2. `cli/updates/<version>.mjs` names it. Then `upgrade` lists every place where your own modules use it.
3. It goes in the version that was named, never in the same one.

Where a change can be made without a person, the same file makes it in your own modules during the upgrade. You see those files before you add `--apply`.
