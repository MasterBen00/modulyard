import { crc32 } from 'node:zlib'
import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

/** A zip file without packing. */
function zip(files: Record<string, string>) {
  const parts: Buffer[] = []
  const list: Buffer[] = []
  let at = 0
  for (const [name, text] of Object.entries(files)) {
    const data = Buffer.from(text)
    const path = Buffer.from(name)
    const same = Buffer.alloc(26)
    same.writeUInt16LE(20, 0)
    same.writeUInt32LE(crc32(data), 10)
    same.writeUInt32LE(data.length, 14)
    same.writeUInt32LE(data.length, 18)
    same.writeUInt16LE(path.length, 22)
    const end = Buffer.alloc(14)
    end.writeUInt32LE(at, 10)
    list.push(Buffer.from('PK\x01\x02\x14\x00', 'latin1'), same, end, path)
    const local = Buffer.concat([Buffer.from('PK\x03\x04', 'latin1'), same, path, data])
    parts.push(local)
    at += local.length
  }
  const table = Buffer.concat(list)
  const end = Buffer.alloc(22)
  end.write('PK\x05\x06', 0, 'latin1')
  end.writeUInt16LE(Object.keys(files).length, 8)
  end.writeUInt16LE(Object.keys(files).length, 10)
  end.writeUInt32LE(table.length, 12)
  end.writeUInt32LE(at, 16)
  return Buffer.concat([...parts, table, end])
}

// Many tools put the lesson in a frame of their own, and look for the record in the pages around it.
const course = zip({
  'imsmanifest.xml': `<?xml version="1.0"?><manifest xmlns="http://www.imsproject.org/xsd/imscp_rootv1p1p2"><metadata><schemaversion>1.2</schemaversion></metadata><organizations default="o"><organization identifier="o"><title>Safe lifting</title>
    <item identifier="a" identifierref="r"><title>Lifting well</title></item><item identifier="b" identifierref="r2"><title>Carrying well</title></item></organization></organizations>
    <resources><resource identifier="r" href="index.html"/><resource identifier="r2" href="inside.html"/></resources></manifest>`,
  'index.html': '<!DOCTYPE html><html><head><title>Lifting</title></head><body style="font-family:sans-serif;margin:0"><iframe src="inside.html" title="Lesson" style="border:0;width:100%;height:90vh"></iframe></body></html>',
  'inside.html': '<!DOCTYPE html><html><head><title>Inside</title><script src="lesson.js"></script></head><body style="font-family:sans-serif;padding:24px"><h1>Lift with your knees</h1><p id="who"></p><button onclick="finish()">I passed</button></body></html>',
  'lesson.js': `var w = window; while (!w.API && w.parent !== w) w = w.parent
    var api = w.API; api.LMSInitialize('')
    addEventListener('load', function () { var signedIn; try { signedIn = document.cookie } catch (e) { signedIn = '' } document.getElementById('who').textContent = 'Hello ' + api.LMSGetValue('cmi.core.student_name') + '. Cookies: ' + (signedIn || 'none') })
    function finish() { api.LMSSetValue('cmi.core.score.raw', '90'); api.LMSSetValue('cmi.core.lesson_status', 'passed'); api.LMSFinish('') }`,
})

test('a course from another tool is added and passed', async ({ page }, info) => {
  await page.goto('/')
  const name = unique('Package')
  const id = await create(page, 'learning.course', { name })
  await page.goto(`/learning/courses/${id}`)
  const main = page.locator('main')
  await main.getByRole('button', { name: 'Add a section' }).click()
  await main.getByRole('textbox', { name: 'Title of section 1' }).fill('All')
  await main.getByRole('button', { name: 'Add a lesson to section 1' }).click()
  await page.getByRole('menuitem', { name: 'Course package' }).click()
  await main.locator('input[type=file][accept=".zip"]').setInputFiles({ name: 'lifting.zip', mimeType: 'application/zip', buffer: course })
  await expect(main.getByText('This package has 2 parts.')).toBeVisible()
  await expect(main.getByRole('textbox', { name: 'Title', exact: false }).last()).toHaveValue('Lifting well')
  await main.getByRole('button', { name: 'Add a lesson for each of the others' }).click()
  await expect(main.getByRole('button', { name: 'Carrying well', exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/package-editor-${info.project.name}.png`, fullPage: true })
  await main.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByText('Saved', { exact: true })).toBeVisible()

  const send = (path: string, body: object) => page.evaluate(async ([path, body]) => {
    const answer = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify(body) })
    if (!answer.ok) throw new Error(await answer.text())
  }, [path, body] as const)
  const editor = await (await page.request.get(`/api/m/learning/courses/${id}`)).json()
  await send(`/api/m/learning/courses/${id}/publish`, { saved: editor.saved })
  await send(`/api/m/learning/courses/${id}/enrol`, { how: 'PERSON', users: [(await (await page.request.get('/api/auth/start')).json()).me.userId] })

  await page.goto('/learning/my')
  await page.getByRole('link', { name: new RegExp(name) }).first().click()
  await main.getByRole('link', { name: 'Start', exact: true }).click()
  await main.getByRole('button', { name: 'Start', exact: true }).click()
  const inside = page.frameLocator('iframe[title="Lifting well"]').frameLocator('iframe')
  await expect(inside.getByText(/Hello .+\. Cookies: none/)).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/package-lesson-${info.project.name}.png` })
  await inside.getByRole('button', { name: 'I passed' }).click()
  await expect.poll(async () => (await (await page.request.get('/api/m/learning/my')).json()).courses.find((c: { name: string }) => c.name === name).progress).toBe(50)
  await main.getByRole('button', { name: 'Close the course' }).click()
  await expect(main.getByText('Your best score is 90%.')).toBeVisible()
})
