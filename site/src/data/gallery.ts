import data from './gallery.json';

type Field = { title: string; kind: string; required: boolean; choices: string[]; link: string };
type Shared = { name: string; title: string; about: string; by: string; group: string; needs: string[] };
export type Plan = Shared & { icon: string; records: { title: string; plural: string; number: string; icon: string; steps: string[]; fields: Field[] }[] };
export type SharedModule = Shared & { version: string; foundation: string; source: string; file: string; sha256: string; key: string; can: string[] };

export const gallery = data as { plans: Plan[]; modules: SharedModule[] };

/** "Finish: Done" is the words of a button and the name of the step. Only the name is shown. */
export const stepNames = (steps: string[]) => steps.map((step) => step.split(': ').at(-1));
