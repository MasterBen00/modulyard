type Entry = [kind: string, title: string, heading: string, href: string, text: string];

const dialog = document.querySelector<HTMLDialogElement>('[data-quick-dialog]')!;
const input = dialog.querySelector('input')!;
const list = dialog.querySelector<HTMLElement>('#quick-results')!;
const note = dialog.querySelector<HTMLElement>('[role="status"]')!;
const hint = note.textContent;
const small = new Set(['a', 'an', 'the', 'to', 'my', 'i', 'how', 'do', 'is', 'in', 'of', 'for', 'and', 'can', 'what', 'with', 'it']);
let entries: Promise<Entry[]> | undefined;
let at = 0;

const load = () => (entries ??= fetch('/search-index.json').then((answer) => {
  if (!answer.ok) throw new Error(String(answer.status));
  return answer.json();
}).catch((error) => { entries = undefined; throw error; }));

function open() {
  if (dialog.open) return;
  dialog.showModal();
  input.select();
  load().catch(() => {});
}

/** How well a text begins one of its words with this one. */
const has = (text: string, word: string) => new RegExp(`(^|[^\\p{L}\\p{N}])${word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`, 'iu').test(text);

function find(all: Entry[], query: string) {
  const every = query.toLowerCase().split(/\s+/).filter(Boolean);
  const words = every.filter((word) => !small.has(word));
  const asked = words.length ? words : every;
  // "updates" also finds "update".
  const stems = asked.map((word) => (word.length > 4 ? word.replace(/(ing|es|s)$/, '') : word));
  const seen = new Map<string, number>();
  return { stems, found: all.map((entry) => {
    const [kind, title, heading, , text] = entry;
    let score = kind === 'Docs' ? 1 : 0;
    for (const word of stems) {
      const here = (has(heading, word) ? 8 : 0) + (has(title, word) ? (heading ? 4 : 9) : 0) + (has(text, word) ? 1 : 0);
      if (!here) return { entry, score: 0 };
      score += here;
    }
    if (`${title} ${heading} ${text}`.toLowerCase().includes(asked.join(' '))) score += 3;
    return { entry, score };
  }).filter(({ score }) => score > 0).sort((a, b) => b.score - a.score)
    // One long page should not fill the whole list.
    .filter(({ entry }) => { const count = seen.get(entry[1]) ?? 0; seen.set(entry[1], count + 1); return count < 3; }).slice(0, 12) };
}

function marked(text: string, stems: string[]) {
  const line = document.createElement('span');
  const pattern = new RegExp(`(${stems.map((word) => word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'iu');
  for (const [index, part] of text.split(new RegExp(pattern, 'giu')).entries()) {
    if (index % 2) line.append(Object.assign(document.createElement('mark'), { textContent: part }));
    else line.append(part);
  }
  return line;
}

function choose(next: number) {
  const links = [...list.children] as HTMLElement[];
  at = links.length ? (next + links.length) % links.length : 0;
  links.forEach((link, index) => link.setAttribute('aria-selected', String(index === at)));
  if (links[at]) input.setAttribute('aria-activedescendant', links[at].id); else input.removeAttribute('aria-activedescendant');
  links[at]?.scrollIntoView({ block: 'nearest' });
}

async function show() {
  const query = input.value.trim();
  let all: Entry[] = [];
  let failed = false;
  if (query) try { all = await load(); } catch { failed = true; }
  if (query !== input.value.trim()) return;
  const { found, stems } = find(all, query);
  list.replaceChildren(...(query ? found : []).map(({ entry: [kind, title, heading, href, text] }, index) => {
    const link = Object.assign(document.createElement('a'), { href, id: `quick-${index}`, tabIndex: -1 });
    link.setAttribute('role', 'option');
    const where = Object.assign(document.createElement('span'), { className: 'quick-where', textContent: heading ? `${kind} › ${title}` : kind });
    const name = marked(heading || title, stems);
    name.className = 'quick-title';
    const first = Math.max(0, text.toLowerCase().indexOf(stems[0]) - 40);
    const about = marked(`${first ? '…' : ''}${text.slice(first, first + 140)}`, stems);
    about.className = 'quick-text';
    link.append(where, name, about);
    link.addEventListener('click', () => dialog.close());
    link.addEventListener('mousemove', () => { if (at !== index) choose(index); });
    return link;
  }));
  input.setAttribute('aria-expanded', String(list.childElementCount > 0));
  note.hidden = list.childElementCount > 0;
  note.textContent = !query ? hint : failed ? 'The search could not be loaded. Check your connection and try again.' : `Nothing found for “${query}”. Try fewer or other words.`;
  choose(0);
}

input.addEventListener('input', show);
input.addEventListener('keydown', (event) => {
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') { event.preventDefault(); choose(at + (event.key === 'ArrowDown' ? 1 : -1)); }
  if (event.key === 'Enter') { event.preventDefault(); (list.children[at] as HTMLElement | undefined)?.click(); }
});
dialog.querySelector('[data-quick-close]')!.addEventListener('click', () => dialog.close());
dialog.addEventListener('click', (event) => { if (event.target === dialog) dialog.close(); });
for (const link of document.querySelectorAll<HTMLAnchorElement>('[data-quick-search]')) {
  if (/Mac|iPhone|iPad/.test(navigator.userAgent)) { const key = link.querySelector('kbd'); if (key) key.dataset.key = '⌘ K'; }
  link.addEventListener('click', (event) => {
    // A phone gets the page for searching, which has more room.
    if (event.ctrlKey || event.metaKey || event.shiftKey || (window.innerWidth < 640 && !link.dataset.quickSearch)) return;
    event.preventDefault();
    open();
  });
}
document.addEventListener('keydown', (event) => {
  const typing = (event.target as HTMLElement).closest?.('input, textarea, select, [contenteditable]');
  if (((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') || (event.key === '/' && !typing)) {
    if (document.querySelector('dialog[open]')) return;
    event.preventDefault();
    open();
  }
});

export {};
