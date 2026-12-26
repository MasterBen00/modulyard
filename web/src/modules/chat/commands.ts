/** What stands after a slash at the very start of a message: the word, and what follows it. */
export function commandIn(text: string): { word: string; text: string } | null {
  const found = /^\/([a-z][a-z-]*)(?:\s+([\s\S]*))?$/.exec(text.trim())
  return found ? { word: found[1]!, text: (found[2] ?? '').trim() } : null
}

/** The commands that fit while the word is still being typed. */
export function fitting<T extends { word: string }>(offers: T[], text: string): T[] {
  const typed = /^\/([a-z-]*)$/.exec(text)
  return typed ? offers.filter((o) => o.word.startsWith(typed[1]!)) : []
}
