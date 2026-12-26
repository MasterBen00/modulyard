const stopWords = new Set(['a', 'an', 'and', 'are', 'can', 'do', 'does', 'for', 'how', 'i', 'in', 'is', 'it', 'my', 'of', 'the', 'to', 'what', 'with', 'you']);

const normalize = (text: string) => text.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').match(/[\p{L}\p{N}]+/gu)?.join(' ') ?? '';
const singular = (word: string) => word.length > 3 && word.endsWith('s') && !word.endsWith('ss') ? word.slice(0, -1) : word;

export function initSiteSearch(page: HTMLElement) {
  const form = page.querySelector<HTMLFormElement>('[data-search-form]')!;
  const input = form.querySelector<HTMLInputElement>('input')!;
  const filter = form.querySelector<HTMLSelectElement>('select')!;
  const results = page.querySelector<HTMLElement>('[data-search-results]')!;
  const list = results.querySelector<HTMLElement>('[data-search-list]')!;
  const count = results.querySelector<HTMLElement>('[data-search-count]')!;
  const empty = results.querySelector<HTMLElement>('[data-search-empty]')!;
  const entries = Array.from(list.querySelectorAll<HTMLElement>('[data-search-kind]'), (node) => {
    const title = normalize(node.querySelector('strong')?.textContent ?? '');
    const summary = node.querySelector('.search-result-summary')?.textContent ?? '';
    const kind = node.dataset.searchKind ?? '';
    const titleWords = new Set(title.split(' ').map(singular));
    const terms = new Set([...titleWords, ...normalize(`${kind} ${node.dataset.searchKeywords ?? ''} ${summary}`).split(' ').map(singular)]);
    return { node, title, titleWords, terms, kind };
  });

  function render() {
    const words = normalize(input.value).split(' ').filter(Boolean);
    const significant = words.filter((word) => !stopWords.has(word));
    const query = (significant.length ? significant : words).map(singular);
    const phrase = words.join(' ');
    const active = query.length > 0 || filter.value !== '';
    const matches = active ? entries
      .filter(({ kind, terms }) => (!filter.value || kind === filter.value) && query.every((word, index) => terms.has(word)
        || (index === query.length - 1 && word.length >= 2 && [...terms].some((term) => term.startsWith(word)))))
      .map(({ node, title, titleWords }) => ({
        node,
        score: query.filter((word) => titleWords.has(word)).length * 3
          + (title.includes(phrase) ? 8 : 0) + (title === phrase ? 5 : 0),
      })).sort((left, right) => right.score - left.score) : [];

    list.replaceChildren(...matches.map(({ node }) => node));
    results.hidden = !active;
    count.textContent = `${matches.length} ${matches.length === 1 ? 'result' : 'results'}`;
    empty.hidden = matches.length > 0;
  }

  function restore() {
    const parameters = new URLSearchParams(window.location.search);
    input.value = (parameters.get('q') ?? '').slice(0, input.maxLength);
    const savedKind = parameters.get('kind') ?? '';
    filter.value = Array.from(filter.options).some(({ value }) => value === savedKind) ? savedKind : '';
    render();
  }

  function save() {
    const url = new URL(window.location.href);
    const query = input.value.trim();
    if (query) url.searchParams.set('q', query);
    else url.searchParams.delete('q');
    if (filter.value) url.searchParams.set('kind', filter.value);
    else url.searchParams.delete('kind');
    window.history.replaceState(null, '', url);
    render();
  }

  form.addEventListener('submit', (event) => { event.preventDefault(); save(); });
  input.addEventListener('input', save);
  filter.addEventListener('change', save);
  window.addEventListener('popstate', restore);
  restore();
  form.hidden = false;
}
