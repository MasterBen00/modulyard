export function initKitComparison(page: HTMLElement) {
  const picker = page.querySelector<HTMLFieldSetElement>('[data-compare-picker]')!;
  const choices = Array.from(picker.querySelectorAll<HTMLInputElement>('input'));
  const defaults = choices.filter((choice) => choice.defaultChecked);
  const selections = page.querySelectorAll<HTMLElement>('[data-compare-kit]');
  const sharedModules = page.querySelectorAll<HTMLElement>('[data-shared-module]');
  const otherModules = page.querySelectorAll<HTMLElement>('[data-other-modules]');
  const status = picker.querySelector<HTMLElement>('[data-compare-status]')!;
  const caption = page.querySelector<HTMLElement>('[data-compare-caption]')!;
  const heading = page.querySelector<HTMLElement>('[data-shared-heading]')!;
  const empty = page.querySelector<HTMLElement>('[data-shared-empty]')!;

  function render(selected: HTMLInputElement[], save = false) {
    const ids = new Set(selected.map((choice) => choice.value));
    const modules = selected.map((choice) => new Set(choice.dataset.kitModules?.split(',')));
    const common = new Set([...modules[0]].filter((id) => modules.every((set) => set.has(id))));
    for (const choice of choices) choice.checked = ids.has(choice.value);
    for (const item of selections) item.hidden = !ids.has(item.dataset.compareKit!);
    for (const item of sharedModules) item.hidden = !common.has(item.dataset.sharedModule!);
    for (const container of otherModules) {
      const items = Array.from(container.querySelectorAll<HTMLElement>('[data-other-module]'));
      for (const item of items) item.hidden = common.has(item.dataset.otherModule!);
      container.querySelector<HTMLElement>('[data-other-empty]')!.hidden = items.some((item) => !item.hidden);
    }
    heading.textContent = selected.length === 2 ? 'Included in both kits' : 'Included in all three kits';
    empty.hidden = common.size > 0;
    const names = selected.map((choice) => choice.labels?.[0]?.textContent?.trim() ?? choice.value);
    const title = new Intl.ListFormat('en').format(names);
    caption.textContent = `Side-by-side comparison of ${title}`;
    status.textContent = `Comparing ${title}.`;
    if (save) {
      const url = new URL(window.location.href);
      if (defaults.length === ids.size && defaults.every((choice) => ids.has(choice.value))) url.searchParams.delete('kits');
      else url.searchParams.set('kits', selected.map((choice) => choice.value).join(','));
      window.history.replaceState(null, '', url);
    }
  }

  function restore() {
    const url = new URL(window.location.href);
    const saved = new Set(url.searchParams.get('kits')?.split(','));
    const restored = choices.filter((choice) => saved.has(choice.value));
    render(restored.length === 2 || restored.length === 3 ? restored : defaults);
  }

  picker.addEventListener('change', (event) => {
    const choice = event.target as HTMLInputElement;
    const selected = choices.filter((option) => option.checked);
    if (selected.length < 2 || selected.length > 3) {
      choice.checked = !choice.checked;
      status.textContent = selected.length < 2 ? 'Keep at least two kits selected.' : 'Deselect a kit before adding another.';
      return;
    }
    render(selected, true);
  });
  picker.querySelector('[data-compare-reset]')?.addEventListener('click', () => render(defaults, true));
  window.addEventListener('popstate', restore);
  restore();
  picker.hidden = false;
}
