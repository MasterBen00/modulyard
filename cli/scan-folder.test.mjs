import assert from 'node:assert/strict'
import { existsSync, mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { look, putAway } from './scan-folder.mjs'

test('sends a file once it has stopped growing, and never loses one', async () => {
  const folder = mkdtempSync(join(tmpdir(), 'scans-'))
  const seen = new Map(), asked = []
  let status = 200
  const send = async (url, wish) => { asked.push(wish.body.get('file').name); return new Response('{}', { status }) }
  const once = () => look(folder, 'https://app.test/', 'x', 'k', seen, send)
  writeFileSync(join(folder, 'a.pdf'), 'one')
  assert.equal(await once(), 0)
  writeFileSync(join(folder, 'a.pdf'), 'one and more')
  assert.equal(await once(), 0)
  assert.equal(await once(), 1)
  assert.ok(existsSync(join(folder, 'sent', 'a.pdf')))
  status = 422
  writeFileSync(join(folder, 'b.exe'), 'x')
  await once(); await once()
  assert.ok(existsSync(join(folder, 'not-accepted', 'b.exe')))
  status = 503
  writeFileSync(join(folder, 'c.pdf'), 'x')
  await once(); await once(); await once()
  assert.ok(existsSync(join(folder, 'c.pdf')))
  status = 403
  await assert.rejects(once)
  assert.ok(existsSync(join(folder, 'c.pdf')))
  writeFileSync(join(folder, 'a.pdf'), 'another')
  putAway(join(folder, 'a.pdf'), join(folder, 'sent'))
  assert.ok(existsSync(join(folder, 'sent', 'a 2.pdf')))
  assert.deepEqual(asked, ['a.pdf', 'b.exe', 'c.pdf', 'c.pdf', 'c.pdf'])
})
