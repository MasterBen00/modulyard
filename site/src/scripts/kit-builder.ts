import moduleData from '../data/generator-modules.json';

export const generatorModules: Readonly<Record<string, readonly string[]>> = moduleData;

export function resolveKitModules(selected: Iterable<string>, dependencies = generatorModules) {
  const included = new Set<string>();
  const requiredBy = new Map<string, string>();
  function add(id: string) {
    if (included.has(id)) return;
    included.add(id);
    for (const dependency of dependencies[id] ?? []) {
      if (!requiredBy.has(dependency)) requiredBy.set(dependency, id);
      add(dependency);
    }
  }
  for (const id of selected) add(id);
  return { included, requiredBy };
}

export function buildKitCommand(name: string, selected: Set<string>, kit: string, defaults: string[]) {
  const safeName = name.trim();
  const folder = safeName.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/-$/, '');
  if (!/^[A-Za-z][A-Za-z0-9 -]*$/.test(safeName) || !/^[a-z][a-z0-9-]{1,39}$/.test(folder)) {
    return { command: '', keepsKit: false, message: 'Use a name starting with a letter, with 2–40 characters after spaces are converted to hyphens.' };
  }
  if (selected.size === 0) return { command: '', keepsKit: false, message: 'Select at least one module.' };

  const keepsKit = Boolean(kit) && defaults.every((id) => selected.has(id));
  const modules = [...selected].filter((id) => !keepsKit || !defaults.includes(id)).sort();
  const kitOption = keepsKit ? ` --kit ${kit}` : '';
  const moduleOption = modules.length ? ` --modules ${modules.join(',')}` : '';
  return {
    command: `node cli/modulyard.mjs new ../${folder} --name "${safeName}"${kitOption}${moduleOption}`,
    keepsKit,
    message: keepsKit
      ? 'This command includes the kit’s roles, shortcuts, and sample company.'
      : 'This command uses the selected modules and their dependencies. Kit-specific roles, shortcuts, and sample company setup come with named kits.',
  };
}
