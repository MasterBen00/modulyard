# Modulyard marketing site

The public site for Modulyard. It uses Astro, TypeScript, Tailwind CSS, and a static build. It lives in the `site` folder of the app and is left out of the apps that people generate.

## Run locally

Requires Node.js 24 or newer.

```powershell
npm ci
npm run dev
```

## Verify and build

```powershell
npm run check
npm run build
npm run check:release
npm run preview
```

After building, run `npm run check:journey` to check the finder, demo, shared kit configuration, and print view in Chrome. The check starts its own local preview on port 44328. To use Playwright's Chromium instead, run `npx playwright install chromium` and set `PLAYWRIGHT_BROWSER_CHANNEL=chromium` before running the check.

## Prepare a release

Use the [maintainer launch checklist](docs/launch-checklist.md) to verify the app, review the marketing site, and prepare release settings. The site’s guided demos use screenshots and can be reviewed locally. Cloudflare builds this folder and publishes it on every push to `main`. `npx wrangler deploy` does the same by hand.

Module copy is in `src/data/catalog.ts`. When the app gains a feature, add it there by hand.

`src/data/kits.json` and `src/data/generator-modules.json` come from `../kits` and the modules’ build files. `npm run build` copies them, `npm run sync` does only that, and `npm run check` fails when they are behind. The order and the icon of each kit belong to the site. Without the app next to it, the site builds with the copies it has.

Take screenshots from a new app with only its sample data, never from one that ran the browser tests: those leave made-up names behind.
