import { describe, expect, it } from 'vitest'
import { importWorking } from './importRun'

describe('import progress', () => {
  it('keeps polling the check and the import until a result is available', () => {
    expect(importWorking('checking')).toBe(true)
    expect(importWorking('running')).toBe(true)
    for (const status of ['checked', 'check_failed', 'done', 'undone'] as const) expect(importWorking(status)).toBe(false)
  })
})
