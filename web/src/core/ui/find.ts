/** Whether every typed word is somewhere in these texts. */
export function matches(typed: string, ...texts: (string | null | undefined)[]) {
  const all = texts.join(' ').toLowerCase()
  return typed.toLowerCase().split(/\s+/).every((word) => all.includes(word))
}
