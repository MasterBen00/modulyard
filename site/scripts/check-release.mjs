import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, resolve, sep } from 'node:path';

const root = resolve(process.argv[2] || 'dist');
const read = (path) => readFileSync(join(root, path), 'utf8');
const pages = readdirSync(root, { recursive: true })
  .filter((file) => file.endsWith('.html') && statSync(join(root, file)).isFile());
assert.ok(pages.includes('index.html') && pages.includes('404.html'), 'Build the marketing site before checking it.');

const homepage = read('index.html');
const preview = homepage.includes('name="robots" content="noindex"');
const canonical = homepage.match(/<link rel="canonical" href="([^"]+)"/)?.[1];
const sitemap = read('sitemap.xml');
const robots = read('robots.txt');
const expected = new Set();
for (const page of pages) {
  const indexPage = page === 'index.html' || page.endsWith(sep + 'index.html');
  const html = read(page);
  assert.ok(!page.startsWith('internal' + sep), `Maintainer page included in the build: ${page}`);
  assert.ok(!/href="(?:\/internal\/|https?:\/\/(?:localhost|127\.0\.0\.1|\[::1\])(?=[:/#?"]))/i.test(html), `Internal link included in ${page}`);
  assert.equal(html.includes('name="robots" content="noindex"'), preview || !indexPage, `Index directive for ${page}`);

  if (canonical && indexPage && !preview) {
    const pathname = '/' + relative(root, join(root, page)).split(sep).slice(0, -1).map(encodeURIComponent).join('/');
    expected.add(new URL(pathname === '/' ? '/' : pathname + '/', canonical).href);
  }
  for (const [, path, hash] of html.matchAll(/(?:href|src)="(\/(?!\/)[^"?#]*)(?:\?[^"#]*)?(?:#([^"]+))?"/g)) {
    const local = path.endsWith('/') ? path + 'index.html' : path;
    const target = join(root, local.slice(1));
    assert.ok(existsSync(target), `${page} links to missing ${path}`);
    if (hash && path.endsWith('/')) assert.ok(readFileSync(target, 'utf8').includes(`id="${hash}"`), `${page} links to missing ${path}#${hash}`);
  }
}
const entries = [...sitemap.matchAll(/<loc>([^<]+)<\/loc>/g)].map((match) => match[1]);
assert.equal(entries.length, expected.size, 'The sitemap must contain each indexable page once.');
assert.deepEqual(new Set(entries), expected, 'The sitemap must match the public site’s pages.');
assert.equal(robots.includes('Sitemap:'), !preview, 'Only the public build advertises its sitemap.');
if (!preview) assert.ok(canonical?.startsWith('https://'), 'Public pages need an HTTPS canonical origin.');
if (canonical) {
  const socialImage = new URL('/images/social-preview.jpg', canonical).href;
  assert.ok(homepage.includes(`property="og:image" content="${socialImage}"`), 'Social previews need an absolute image URL.');
  assert.ok(statSync(join(root, 'images', 'social-preview.jpg')).size > 0, 'Social preview image was not built.');
}

console.log(`Verified ${pages.length} pages, local links, indexing, sitemap, and social metadata for the ${preview ? 'preview' : 'public'} build.`);
