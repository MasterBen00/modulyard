import kits from '../data/kits.json';

export const shortlistKey = 'modulyard:evaluation-shortlist';
export const shortlistLimit = 3;
const knownKits = new Set(kits.map(({ id }) => id));

export type SavedKit = {
  id: string;
  configuration?: { name: string; modules: string[] };
  workflow?: string;
  tried?: boolean;
};

export function readShortlist(): SavedKit[] {
  try {
    const data: unknown = JSON.parse(localStorage.getItem(shortlistKey) ?? '[]');
    if (!Array.isArray(data)) return [];
    const cases = new Map<string, SavedKit>();
    for (const item of data) {
      if (!item || !knownKits.has(item.id) || cases.has(item.id)) continue;
      const { configuration } = item;
      const entry: SavedKit = { id: item.id };
      if (configuration && typeof configuration.name === 'string' && Array.isArray(configuration.modules)) {
        entry.configuration = { name: configuration.name.slice(0, 80), modules: configuration.modules.filter((id: unknown) => typeof id === 'string').slice(0, 50) };
      }
      if (typeof item.workflow === 'string') entry.workflow = item.workflow.slice(0, 240);
      if (item.tried === true) entry.tried = true;
      cases.set(entry.id, entry);
      if (cases.size === shortlistLimit) break;
    }
    return [...cases.values()];
  } catch {
    return [];
  }
}

export function writeShortlist(items: SavedKit[]) {
  try {
    localStorage.setItem(shortlistKey, JSON.stringify(items));
    return true;
  } catch {
    return false;
  }
}

export function saveKit(id: string, configuration?: SavedKit['configuration']) {
  if (!knownKits.has(id)) return 'Choose a starter kit before saving.';
  const items = readShortlist();
  const existing = items.find((item) => item.id === id);
  if (existing) {
    if (!configuration) return 'This kit is already in your shortlist.';
    existing.configuration = configuration;
  } else {
    if (items.length >= shortlistLimit) return 'Your shortlist is full. Remove a kit before saving another.';
    items.push({ id, configuration });
  }
  return writeShortlist(items) ? (configuration ? 'Setup plan saved to your shortlist.' : 'Kit saved to your shortlist.')
    : 'Could not save in this browser. Check whether site storage is allowed.';
}

export function savedKitUrl(item: SavedKit) {
  const params = new URLSearchParams({ kit: item.id });
  if (item.configuration) {
    params.set('name', item.configuration.name);
    params.set('modules', item.configuration.modules.join(','));
  }
  return `/kits/build/?${params}`;
}
