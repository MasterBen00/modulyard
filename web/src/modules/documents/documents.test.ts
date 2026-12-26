import { describe, expect, it } from 'vitest'
import { lookOf, pathTo, treeOf, type Folder } from './documents'

const folder = (id: string, parentId: string | null): Folder => ({ id, parentId, name: id, level: 1, ownRulesOnly: false, mayEdit: false })
const folders = [folder('b', 'a'), folder('a', null), folder('c', 'b'), folder('d', null)]

describe('folders', () => {
  it('shows the way from the top', () => {
    expect(pathTo(folders, 'c').map((f) => f.id)).toEqual(['a', 'b', 'c'])
    expect(pathTo(folders, 'gone')).toEqual([])
  })
  it('puts each folder below its parent', () => {
    expect(treeOf(folders).map((t) => `${t.folder.id}${t.depth}`)).toEqual(['a0', 'b1', 'c2', 'd0'])
  })
})

describe('previews', () => {
  it('never shows a drawing or page as active content', () => {
    expect(lookOf({ kind: 'svg', previewState: 'NONE' })).toBe('NONE')
    expect(lookOf({ kind: 'html', previewState: 'NONE' })).toBe('TEXT')
  })
  it('waits for the PDF of an office file', () => {
    expect(lookOf({ kind: 'docx', previewState: 'WAITING' })).toBe('WAITING')
    expect(lookOf({ kind: 'docx', previewState: 'READY' })).toBe('PDF')
  })
})
