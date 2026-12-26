// The documentation is written once, in the docs folder of the app. This turns those files into pages of the site.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join, posix, resolve } from 'node:path';
import { createSatteriMarkdownProcessor } from '@astrojs/markdown-satteri';
import { forPeople } from '../../../cli/guides.mjs';
import { sourceUrl } from './release';

/** The app is next to the site. The build runs in the folder of the site. */
export const docsFolder = resolve(process.cwd(), '../docs');

type Listed = { file: string; slug: string; title?: string; summary: string };
export const groups: { title: string; text: string; pages: Listed[] }[] = [
  { title: 'Start here', text: 'Install it, sign in, and find your way.', pages: [
    { file: 'using/README.md', slug: 'start-here', title: 'New here?', summary: 'What Modulyard is, and which guide to open for what you want.' },
    { file: 'using/1-set-up.md', slug: 'set-up', summary: 'From an empty computer to a running app: one module, a kit, or everything.' },
    { file: 'using/2-first-day.md', slug: 'your-first-day', summary: 'Your company, your people, and your first records.' },
    { file: 'using/3-around-the-app.md', slug: 'around-the-app', summary: 'Lists, forms, search, files, and bringing in your data.' },
    { file: 'using/10-words.md', slug: 'words', summary: 'What the words in the app mean.' },
  ] },
  { title: 'Everyday work', text: 'Do the daily jobs of your business.', pages: [
    { file: 'using/4-sell.md', slug: 'sell', summary: 'Deals, quotes, orders, the till, the online store, and subscriptions.' },
    { file: 'using/5-stock.md', slug: 'buy-store-make-deliver', summary: 'Purchasing, stock, manufacturing, and delivery.' },
    { file: 'using/6-services.md', slug: 'services', summary: 'Projects, bookings, rental, property, assets, and the help desk.' },
    { file: 'using/7-people.md', slug: 'people', summary: 'Employees, leave, payroll, and learning.' },
    { file: 'using/8-money.md', slug: 'money', summary: 'Invoices, payments, the books, reports, and compliance.' },
    { file: 'using/9-work-together.md', slug: 'work-together', summary: 'Contacts, documents, team chat, automation, and connections.' },
  ] },
  { title: 'Build your own app', text: 'Work on the code, and stay up to date.', pages: [
    { file: 'guide/1-start.md', slug: 'start-in-ten-minutes', summary: 'Make an app, run it, and know which folder to work in.' },
    { file: 'RUN-LOCALLY.md', slug: 'run-locally', summary: 'All in Docker, or each part apart while you change code.' },
    { file: 'guide/2-your-own-module.md', slug: 'your-own-module', summary: 'Build a workshop module step by step.' },
    { file: 'guide/3-extend.md', slug: 'extend', summary: 'Records, fields, screens, rules, reports, and connections of your own.' },
    { file: 'guide/4-testing.md', slug: 'testing', summary: 'Run all tests or only some, and write your own.' },
    { file: 'guide/6-change-an-app.md', slug: 'update-your-app', title: 'Update or change your app', summary: 'Get the latest version, add a module, or change the look.' },
    { file: 'guide/7-versions.md', slug: 'versions', summary: 'What stays the same between versions.' },
    { file: 'guide/8-share-a-module.md', slug: 'share-a-module', summary: 'Pack a module for others, or put theirs in your app.' },
    { file: 'ARCHITECTURE.md', slug: 'architecture', summary: 'The parts, the tools, and how they work together.' },
    { file: 'guide/5-decisions.md', slug: 'decisions', summary: 'The reasons behind the main choices.' },
  ] },
  { title: 'Put it online', text: 'Let your team and customers use it.', pages: [
    { file: 'guide/9-on-a-server.md', slug: 'on-a-server', summary: 'One server with Docker, https, backups, and updates.' },
    { file: 'guide/10-without-docker.md', slug: 'without-docker', summary: 'AWS, Hostinger, and others, without Docker.' },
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

/** Links between the files become links between the pages. Everything else opens where it is. */
function link(href: string, file: string) {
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
const block = (language: string, code: string) => `<div class="code-block" data-code-block><div class="code-bar"><span>${LABELS[language] ?? 'Text'}</span><button class="copy-command" type="button" aria-label="Copy" data-copy hidden><span data-copy-label>Copy</span></button><span class="sr-only" role="status" data-copy-status></span></div><pre><code>${code.trimEnd()}</code></pre></div>`;

const markdown = await createSatteriMarkdownProcessor({ syntaxHighlight: false, features: { smartPunctuation: false } });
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
    .replace(/<pre[^>]*><code(?: class="language-(\w+)")?[^>]*>([\s\S]*?)<\/code><\/pre>/g, (_, language, inside) => block(language, inside))
    // An address on the reader's own computer is something to read, not a link.
    .replace(/<a href="https?:\/\/localhost[^"]*">([\s\S]*?)<\/a>/g, '<code>$1</code>')
    .replace(/<a href="([^"]+)"/g, (_, href) => `<a ${link(href, file)}`)
    .replace(/src="\/docs\/images\/([^"]+)"/g, (src, name) => `loading="lazy" ${sizeOf(name)} ${src}`)
    .replace(/<thead>\s*<tr>(?:\s*<th[^>]*>\s*<\/th>)+\s*<\/tr>\s*<\/thead>/g, '')
    .replace(/<table>/g, () => `<div class="doc-table" role="region" aria-label="Table ${(tables += 1)}" tabindex="0"><table>`).replace(/<\/table>/g, '</table></div>');
  const summary = given?.summary ?? /^(?!#|\*\*|\n)(.+)$/m.exec(text.trim())?.[1].replace(/\[([^\]]+)\]\([^)]*\)|[*`]/g, '$1') ?? title;
  return { file, slug, title, summary, html, module, href: `/docs/${slug}/`, headings: metadata.headings.filter(({ depth }) => depth === 2).map(({ slug: id, text: name }) => ({ id, text: name })) };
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
