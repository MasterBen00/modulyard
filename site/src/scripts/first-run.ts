export function initFirstRunChecklist(checklist: HTMLElement, kit = 'wholesale') {
  const storageKey = `modulyard:${kit}:first-run`;
  const boxes = Array.from(checklist.querySelectorAll<HTMLInputElement>('input[type="checkbox"]'));
  const progress = checklist.querySelector<HTMLElement>('[data-checklist-progress]');
  if (!progress) return;

  try {
    const saved: unknown = JSON.parse(localStorage.getItem(storageKey) ?? '[]');
    if (Array.isArray(saved)) {
      for (const box of boxes) box.checked = saved.includes(box.value);
    }
  } catch {
    // The checklist still works when browser storage is unavailable.
  }

  const completed = () => boxes.filter((box) => box.checked).map((box) => box.value);
  const render = () => { progress.textContent = `${completed().length} of ${boxes.length} complete`; };
  checklist.addEventListener('change', () => {
    render();
    try {
      localStorage.setItem(storageKey, JSON.stringify(completed()));
    } catch {
      // Keep the current marks visible for this page visit.
    }
  });
  render();
  progress.hidden = false;
}
