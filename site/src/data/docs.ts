// The documentation is written once, in the docs folder of the app. This turns those files into pages of the site.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join, posix, resolve } from 'node:path';
import { createSatteriMarkdownProcessor } from '@astrojs/markdown-satteri';
import { forPeople } from '../../../cli/guides.mjs';
import kits from './kits.json';
import { sourceUrl } from './release';

/** The app is next to the site. The build runs in the folder of the site. */
export const docsFolder = resolve(process.cwd(), '../docs');

/** `short` is the name in the menu, when the title is long. */
type Listed = { file: string; slug: string; title?: string; short?: string; summary: string };
const kitPages = kits.map(({ id, title }) => ({
  file: `kits/${id}.md`, slug: `kits/${id}`, short: title,
  summary: `Staff roles, a working day, and month-end work for the ${title} kit.`,
}));
export const groups: { title: string; text: string; pages: Listed[] }[] = [
  { title: 'Start here', text: 'Install it, sign in, and find your way.', pages: [
    { file: 'using/README.md', slug: 'start-here', title: 'New here?', summary: 'What Modulyard is, and which guide to open for what you want.' },
    { file: 'using/1-set-up.md', slug: 'set-up', short: 'Set it up', summary: 'From an empty computer to a running app: one module, a kit, or everything.' },
    { file: 'using/13-upgrade.md', slug: 'upgrade', short: 'Upgrade Modulyard', summary: 'Back up and update your existing app while keeping your data.' },
    { file: 'using/2-first-day.md', slug: 'your-first-day', summary: 'Your company, your people, and your first records.' },
    { file: 'using/3-around-the-app.md', slug: 'around-the-app', short: 'Around the app', summary: 'Lists, forms, search, files, and bringing in your data.' },
    { file: 'using/10-words.md', slug: 'words', summary: 'What the words in the app mean.' },
  ] },
  { title: 'Everyday work', text: 'Do the daily jobs of your business.', pages: [
    { file: 'using/12-kits-and-modules.md', slug: 'kits-and-modules', short: 'Kits and modules', summary: 'Find your kit workflow, module guides, and optional provider connections.' },
    { file: 'using/4-sell.md', slug: 'sell', summary: 'Deals, quotes, orders, the till, the online store, and subscriptions.' },
    { file: 'using/11-online-store.md', slug: 'online-store', short: 'Online store', summary: 'Products, payment, delivery, and going online with your own shop.' },
    { file: 'using/5-stock.md', slug: 'buy-store-make-deliver', short: 'Stock and delivery', summary: 'Purchasing, stock, manufacturing, and delivery.' },
    { file: 'using/6-services.md', slug: 'services', summary: 'Projects, bookings, rental, property, assets, the help desk, and restaurant, hotel, school, gym, repair shop, field service, construction, pharmacy, events and tickets, charity, car workshop, farm, law office, laundry, and storage for others.' },
    { file: 'using/7-people.md', slug: 'people', summary: 'Employees, leave, payroll, and learning.' },
    { file: 'using/8-money.md', slug: 'money', short: 'Money', summary: 'Invoices, payments, the books, reports, and compliance.' },
    { file: 'using/9-work-together.md', slug: 'work-together', summary: 'Contacts, documents, team chat, automation, connections, and your own AI assistant.' },
  ] },
  { title: 'Kits', text: 'Follow a working day with your kit.', pages: kitPages },
  { title: 'Build your own app', text: 'Work on the code, and stay up to date.', pages: [
    { file: 'guide/1-start.md', slug: 'start-in-ten-minutes', short: 'Quick start', summary: 'Make an app, run it, and know which folder to work in.' },
    { file: 'RUN-LOCALLY.md', slug: 'run-locally', short: 'Run it locally', summary: 'All in Docker, or each part apart while you change code.' },
    { file: 'guide/2-your-own-module.md', slug: 'your-own-module', short: 'Tutorial: your module', summary: 'Build a workshop module step by step.' },
    { file: 'guide/3-extend.md', slug: 'extend', short: 'Extend the app', summary: 'Records, fields, screens, rules, reports, and connections of your own.' },
    { file: 'guide/4-testing.md', slug: 'testing', summary: 'Run all tests or only some, and write your own.' },
    { file: 'guide/6-change-an-app.md', slug: 'update-your-app', title: 'Update or change your app', summary: 'Get the latest version, add a module, or change the look.' },
    { file: 'guide/7-versions.md', slug: 'versions', short: 'Versions', summary: 'What stays the same between versions.' },
    { file: 'guide/8-share-a-module.md', slug: 'share-a-module', short: 'Share a module', summary: 'Pack a module for others, or put theirs in your app.' },
    { file: 'guide/12-commands-and-settings.md', slug: 'commands-and-settings', summary: 'Every command and every setting, in one place.' },
    { file: 'ARCHITECTURE.md', slug: 'architecture', summary: 'The parts, the tools, and how they work together.' },
    { file: 'guide/5-decisions.md', slug: 'decisions', short: 'Design decisions', summary: 'The reasons behind the main choices.' },
  ] },
  { title: 'Help build Modulyard', text: 'Change the suite itself, for everybody.', pages: [
    { file: 'contribute/starter-tasks.md', slug: 'starter-tasks', summary: 'Where small tasks are, and what is always welcome.' },
    { file: 'contribute/first-module.md', slug: 'first-built-in-module', short: 'A built-in module', summary: 'Add a small module to the suite, from an empty folder to its kit.' },
    { file: 'contribute/map.md', slug: 'code-map', short: 'Code map', summary: 'What you want to change, and where to look.' },
  ] },
  { title: 'Put it online', text: 'Let your team and customers use it.', pages: [
    { file: 'guide/9-on-a-server.md', slug: 'on-a-server', short: 'On a server with Docker', summary: 'One server with Docker, https, backups, and updates.' },
    { file: 'guide/10-without-docker.md', slug: 'without-docker', short: 'Without Docker', summary: 'AWS, Hostinger, and others, without Docker.' },
    { file: 'guide/11-email.md', slug: 'email', summary: 'Connect your mail service, so emails reach real inboxes.' },
  ] },
];

const markdownFiles = () => readdirSync(docsFolder, { recursive: true, encoding: 'utf8' }).map((file) => file.replaceAll('\\', '/')).filter((file) => file.endsWith('.md'));
const listed = new Set(groups.flatMap(({ pages }) => pages.map(({ file }) => file)));
const moduleFiles = markdownFiles().filter((file) => file.startsWith('modules/')).sort();
const forgotten = markdownFiles().filter((file) => !listed.has(file) && !moduleFiles.includes(file));
if (forgotten.length) throw new Error(`Give these guides a place in src/data/docs.ts: ${forgotten.join(', ')}`);

const slugOf = (file: string) => `modules/${file.replace(/^modules\/\d+-|\.md$/g, '')}`;
const paths = new Map<string, string>([
  ...groups.flatMap(({ pages }) => pages.map(({ file, slug }) => [file, slug] as const)),
  ...moduleFiles.map((file) => [file, slugOf(file)] as const),
]);

/** A drawing in text becomes sentences, so that everybody can read it. */
function drawing(code: string) {
  const names = new Map([...code.matchAll(/(\w+)[[(]+([^\])]+)[\])]+/g)].map((m) => [m[1], m[2]]));
  const to = new Map<string, string[]>();
  for (const [, from, target] of code.replace(/[[(]+[^\])]+[\])]+/g, '').matchAll(/(\w+) *--> *(\w+)/g)) to.set(from, [...(to.get(from) ?? []), names.get(target) ?? target]);
  return [...to].map(([from, targets]) => `- **${names.get(from) ?? from}** uses: ${targets.join(', ')}`).join('\n');
}

const escaped = (text: string) => text.replace(/[&"]/g, (sign) => (sign === '&' ? '&amp;' : '&quot;'));
const source = sourceUrl();
const HERE = 'https://modulyard.baniamin.com';

/** Links between the files become links between the pages. Everything else opens where it is. */
function link(href: string, file: string) {
  // Guides that go along with an app name this site by its full address.
  if (href.startsWith(HERE)) return `href="${href.slice(HERE.length)}"`;
  if (/^(https?:|mailto:)/.test(href)) return `href="${href}" target="_blank" rel="noopener"`;
  if (href.startsWith('#')) return `href="${href}"`;
  const [path, hash] = href.split('#');
  const target = posix.normalize(posix.join('docs', posix.dirname(file), path));
  const slug = paths.get(target.replace(/^docs\//, ''));
  if (target.startsWith('docs/') && slug) return `href="/docs/${slug}/${hash ? `#${hash}` : ''}"`;
  if (/^docs\/modules\/?$/.test(target)) return 'href="/docs/#modules"';
  if (!existsSync(join(docsFolder, '..', target))) throw new Error(`docs/${file} links to ${href}, which is not there.`);
  return source ? `href="${escaped(`${source}/blob/main/${target}${hash ? `#${hash}` : ''}`)}" target="_blank" rel="noopener"` : 'href="/docs/"';
}

/** So that the text does not jump when a picture comes in. */
function sizeOf(name: string) {
  const file = readFileSync(join(docsFolder, 'using', 'images', name));
  // Only the plain kind of WebP has its size here.
  return file.toString('latin1', 12, 16) === 'VP8 ' ? `width="${file.readUInt16LE(26) & 0x3fff}" height="${file.readUInt16LE(28) & 0x3fff}"` : '';
}

const LABELS: Record<string, string> = { powershell: 'Terminal', shell: 'Terminal', bash: 'Server or Mac terminal', java: 'Java', sql: 'SQL', ts: 'TypeScript', vue: 'Vue', json: 'JSON', text: 'Text' };
const block = (language: string, code: string) => `<div class="code-block" data-code-block><div class="code-bar"><span>${LABELS[language] ?? 'Text'}</span><button class="copy-command" type="button" data-copy hidden><span data-copy-label>Copy</span></button><span class="sr-only" role="status" data-copy-status></span></div><pre tabindex="0"><code>${code.trimEnd()}</code></pre></div>`;

const markdown = await createSatteriMarkdownProcessor({ syntaxHighlight: { type: 'shiki' },
  // Each colour has a light and a dark side, and follows the page.
  shikiConfig: { themes: { light: 'github-light-high-contrast', dark: 'github-dark-high-contrast' }, defaultColor: 'light-dark()' },
  features: { smartPunctuation: false } });
async function page(file: string, slug: string, given?: Partial<Listed>) {
  const module = file.startsWith('modules/');
  const written = readFileSync(join(docsFolder, file), 'utf8').replaceAll('\r\n', '\n');
  const open = module ? [...written.matchAll(/^- \[ \] .*$/gm)].map(([line]) => line.replace('- [ ]', '-')) : [];
  let text = module ? forPeople(written) : written;
  if (open.length) text += `\n## Not built yet\n\n${open.join('\n')}\n`;
  const title = given?.title ?? /^# (.+)/.exec(text)?.[1] ?? slug;
  text = text.replace(/^# .+\n/, '').replace(/```mermaid\n([\s\S]*?)```/g, (_, code) => drawing(code));
  text = text.replaceAll('](images/', '](/docs/images/');
  // The page has a list of its headings already.
  text = text.replace(/^(?:\[[^\]]+\]\(#[^)]+\)(?: · )?){2,}\n/m, '');
  const { code, metadata } = await markdown.render(text);
  let tables = 0;
  const html = code
    .replace(/<pre([^>]*)><code[^>]*>([\s\S]*?)<\/code><\/pre>/g, (_, about, inside) => block(/data-language="(\w+)"/.exec(about)?.[1] ?? 'text', inside))
    // An address on the reader's own computer is something to read, not a link.
    .replace(/<a href="https?:\/\/localhost[^"]*">([\s\S]*?)<\/a>/g, '<code>$1</code>')
    .replace(/<a href="([^"]+)"/g, (_, href) => `<a ${link(href, file)}`)
    .replace(/<h([23]) id="([^"]+)">([\s\S]*?)<\/h\1>/g, (_, level, id, inside) => `<h${level} id="${id}">${inside}<a class="docs-anchor" href="#${id}" aria-label="Link to this part">#</a></h${level}>`)
    // The kit captures have one fixed size and come in light theme.
    .replace(/<img[^>]*src="\/docs\/images\/([^"]+)"[^>]*>/g, (img, name) => {
      if (file.startsWith('kits/')) return img.replace('<img', '<img loading="lazy" width="1280" height="800"');
      // Each picture in using/ has a dark twin, for the dark site.
      const sized = img.replace('<img', `<img loading="lazy" ${sizeOf(name)}`);
      return sized.replace('<img', '<img class="shot-light"') + sized.replace('<img', '<img class="shot-dark"').replace('.webp', '-dark.webp');
    })
    .replace(/<thead>\s*<tr>(?:\s*<th[^>]*>\s*<\/th>)+\s*<\/tr>\s*<\/thead>/g, '')
    .replace(/<table>/g, () => `<div class="doc-table" role="region" aria-label="Table ${(tables += 1)}" tabindex="0"><table>`).replace(/<\/table>/g, '</table></div>');
  const summary = given?.summary ?? /^(?!#|\*\*|\n)(.+)$/m.exec(text.trim())?.[1].replace(/\[([^\]]+)\]\([^)]*\)|[*`]/g, '$1') ?? title;
  return { file, slug, title, short: given?.short ?? title, summary, html, module, href: `/docs/${slug}/`, headings: metadata.headings.filter(({ depth }) => depth === 2 || depth === 3).map(({ depth, slug: id, text: name }) => ({ depth, id, text: name })) };
}

export const docs = await Promise.all([
  ...groups.flatMap(({ pages }) => pages.map((entry) => page(entry.file, entry.slug, entry))),
  ...moduleFiles.map((file) => page(file, slugOf(file))),
]);
/** The same groups, with the modules last, as they stand in the menu. */
export const docGroups = [
  ...groups.map(({ title, text, pages }) => ({ id: title.toLowerCase().replaceAll(' ', '-'), title, text, pages: pages.map(({ file }) => docs.find((doc) => doc.file === file)!) })),
  { id: 'modules', title: 'Every module', text: 'All functions of each module, and what is not built yet.', pages: docs.filter(({ module }) => module) },
];

const plain = (html: string) => html.replace(/<div class="code-bar">[\s\S]*?<\/div>/g, ' ').replace(/<a class="docs-anchor"[^>]*>#<\/a>/g, '').replace(/<\/?(?:span|strong|em|a|code)\b[^>]*>/g, '').replace(/<[^>]+>/g, ' ')
  .replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&quot;', '"').replaceAll('&#39;', "'").replaceAll('&#x27;', "'").replaceAll('&amp;', '&').replace(/\s+/g, ' ').trim();
/** Each part of each page, for the quick search. */
export const docParts = docs.flatMap(({ title, href, html, summary }) => {
  const [start, ...parts] = html.split(/(?=<h[23] id=")/);
  return [{ title, heading: '', href, text: `${summary} ${plain(start)}` }, ...parts.map((part) => {
    const [, id, name] = /^<h[23] id="([^"]+)">([\s\S]*?)<\/h[23]>/.exec(part)!;
    return { title, heading: plain(name), href: `${href}#${id}`, text: plain(part.replace(/^<h[23][\s\S]*?<\/h[23]>/, '')) };
  })];
});
