import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a tenant and an owner see their home in the portal', async ({ page, browser }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const place = unique('Quiet court')
  const mail = (who: string) => `${who}-${place.toLowerCase().replace(/\W+/g, '-')}@example.test`
  const owner = await create(page, 'contacts.contact', { name: `Lora ${place}`, kind: 'PERSON', supplier: true, email: mail('lora') })
  const tenant = await create(page, 'contacts.contact', { name: `Tina ${place}`, kind: 'PERSON', customer: true, email: mail('tina') })
  const house = await create(page, 'property.property', { name: place, kind: 'HOMES' })
  const unit = await create(page, 'property.unit', { name: `Flat 1 ${place}`, propertyId: house, kind: 'HOME', rent: 1000, owners: [{ contactId: owner, share: 100 }] })
  const today = new Date()
  const starts = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-01`
  const lease = await create(page, 'property.lease', { unitId: unit, contactId: tenant, startsOn: starts, rent: 1000, firstOfMonth: true })
  await page.goto(`/r/property.lease/${lease}`)
  const { csrf } = { csrf: (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' }
  expect((await page.request.post(`/api/records/property.lease/${lease}/actions/start`, { headers: { 'X-XSRF-TOKEN': csrf } })).ok()).toBe(true)
  await create(page, 'property.hall', { name: `Party room ${place}`, propertyId: house, opens: '10:00', closes: '22:00', price: 25 })
  await create(page, 'property.visitor', { name: 'Gus Guest', unitId: unit, why: 'Delivery' })
  const { url } = await (await page.request.get('/api/contacts/portal')).json()

  for (const [who, contact, sees] of [['tina', tenant, 'Gus Guest'], ['lora', owner, 'What I own']] as const) {
    await create(page, 'contacts.portal_person', { active: true, name: who, email: mail(who), contactId: contact })
    const context = await browser.newContext({ ...info.project.use, storageState: undefined })
    const guest = await context.newPage()
    await guest.goto(url)
    await guest.getByLabel('Email (required)').fill(mail(who))
    await guest.getByRole('button', { name: 'Send me a code' }).click()
    let code = ''
    await expect.poll(async () => {
      const found = await (await guest.request.get(`${process.env.MAIL_URL}/api/v1/search?query=${encodeURIComponent(`to:${mail(who)} subject:code`)}`)).json()
      return (code = (found.messages?.[0]?.Subject ?? '').replace(/\D/g, ''))
    }, { timeout: 15_000 }).toMatch(/^\d{6}$/)
    await guest.getByLabel('Code from the email (required)').fill(code)
    await guest.getByRole('button', { name: 'Sign in' }).click()
    await expect(guest.getByText(sees).first()).toBeVisible()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: `test-results/shots/resident-${who}-${info.project.name}.png`, fullPage: true })
    await context.close()
  }
})
