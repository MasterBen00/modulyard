// Copies the kits and the modules' needs from the app into the site, so the two never tell different stories.
// `--check` changes nothing and fails when the site is behind.
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const generator = new URL('../../cli/modulyard.mjs', import.meta.url);
if (!existsSync(generator)) {
  console.log('The app is not next to the site, so its kits and modules stay as they were.');
} else {
  const { kits, needs } = await import(generator);
  const { readGallery } = await import(new URL('../../cli/gallery.mjs', import.meta.url));
  const file = (name) => fileURLToPath(new URL(`../src/data/${name}.json`, import.meta.url));
  const read = (name) => readFileSync(file(name), 'utf8').replaceAll('\r\n', '\n');
  const app = kits();
  // The order and the icons belong to the site. Everything else comes from the app.
  const shown = JSON.parse(read('kits'));
  const missing = Object.keys(app).filter((id) => !shown.some((kit) => kit.id === id));
  if (missing.length) throw new Error(`Add an entry with an id and an icon to src/data/kits.json, and an example to src/data/kit-examples.ts, for: ${missing.join(', ')}`);
  const fresh = {
    kits: shown.filter(({ id }) => app[id]).map(({ id, icon }) => ({
      id, title: app[id].title, description: app[id].about, modules: app[id].modules, roles: app[id].roles.map((role) => role.name), icon,
    })),
    'generator-modules': Object.fromEntries(Object.entries(needs()).sort(([a], [b]) => a.localeCompare(b))),
    gallery: readGallery(fileURLToPath(new URL('../../gallery', import.meta.url)), fileURLToPath(new URL('../../', import.meta.url))),
  };
  const { foundation } = JSON.parse(readFileSync(new URL('../../modulyard.json', import.meta.url), 'utf8'));
  if (!readFileSync(new URL('../src/data/whats-new.ts', import.meta.url), 'utf8').includes(`version: '${foundation}'`)) {
    throw new Error(`Write what is new in version ${foundation} in src/data/whats-new.ts.`);
  }
  for (const [name, value] of Object.entries(fresh)) {
    if (JSON.stringify(JSON.parse(read(name))) === JSON.stringify(value)) continue;
    if (process.argv.includes('--check')) {
      console.error(`src/data/${name}.json is behind the app. Run: npm run sync`);
      process.exitCode = 1;
    } else {
      writeFileSync(file(name), `${JSON.stringify(value, null, 2)}\n`);
      console.log(`Updated src/data/${name}.json from the app.`);
    }
  }
}
