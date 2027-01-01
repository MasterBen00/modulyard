import { expect, test, type Page } from '@playwright/test'
import { create, dayAhead, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const values = async (page: Page, type: string, id: string) => (await kitRequest<{ record: { values: Record<string, unknown> } }>(page, `/api/records/${type}/${id}`)).record.values

test('From the prescription to the patient, the insurer and the next time', async ({ page, browser }, info) => {
  test.setTimeout(240_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const penicillin = await create(page, 'pharmacy.substance', { name: unique('Penicillin'), family: unique('Penicillins') })
  const strong = await create(page, 'pharmacy.substance', { name: unique('Strong painkiller') })
  const [unit] = (await kitRequest<{ rows: { id: string }[] }>(page, '/api/records/catalogue.unit/find', 'POST', {})).rows
  const supplier = await create(page, 'contacts.contact', { name: unique('Wholesaler'), kind: 'ORGANISATION', supplier: true })
  const medicine = async (name: string, substance: string, more: object) => {
    const itemId = await create(page, 'catalogue.item', { name, kind: 'GOODS', state: 'ACTIVE', unitId: unit!.id, salesPrice: 2, cost: 1 })
    const id = await create(page, 'pharmacy.medicine', { itemId, supply: 'PRESCRIPTION', form: 'Tablet', strength: '10 mg', warnings: 'Do not drive', lines: [{ substanceId: substance, amount: '10 mg' }], ...more })
    const receipt = await create(page, 'inventory.receipt', { contactId: supplier, lines: [{ itemId, quantity: 100, cost: 1 }] })
    await kitRequest(page, `/api/records/inventory.receipt/${receipt}/actions/receive`, 'POST')
    return { id, itemId }
  }
  const antibioticName = unique('Antibiotic')
  const painName = unique('Safe pill')
  const antibiotic = await medicine(antibioticName, penicillin, {})
  const pain = await medicine(painName, strong, { controlled: true })
  const insurer = await create(page, 'pharmacy.plan', { name: unique('Health fund'), contactId: supplier, patientPercent: 25, patientFixed: 0, everything: true, claimDays: 30 })
  const doctorName = unique('Dr Weiss')
  const doctor = await create(page, 'pharmacy.prescriber', { name: doctorName })
  const patientName = unique('Ada Fields')
  const contact = await create(page, 'contacts.contact', { name: patientName, kind: 'PERSON', customer: true, email: `${unique('ada').replace(' ', '-')}@example.test` })
  const patient = await create(page, 'pharmacy.patient', { contactId: contact, bornOn: '1980-05-17', noAllergies: false, allergies: [{ substanceId: penicillin, text: 'Rash' }], planId: insurer, memberNumber: 'M-77' })

  const pharmacist = await inviteIntoKit(page, browser, info.project.use, 'Pharmacist')
  const assistant = await inviteIntoKit(page, browser, info.project.use, 'Pharmacy assistant')
  const accountant = await inviteIntoKit(page, browser, info.project.use, 'Accountant')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    // The assistant writes the prescription down and makes it ready.
    const rx = await create(assistant, 'pharmacy.prescription', { patientId: patient, prescriberId: doctor, date: dayAhead(-1), lines: [{ medicineId: antibiotic.id, quantity: 20, dose: '1 tablet twice a day', days: 10, refills: 2 }, { medicineId: pain.id, quantity: 10, dose: '1 tablet at night', days: 10, refills: 0 }] })
    await assistant.goto(`${origin}/r/pharmacy.prescription/${rx}`)
    await assistant.getByRole('region', { name: 'Hand out' }).getByRole('button', { name: 'Make it ready' }).click()
    await expect(assistant).toHaveURL(/pharmacy\/bench\//)
    const fill = assistant.url().split('/').pop()!
    await expect(assistant.getByRole('heading', { name: patientName })).toBeVisible()
    await expect(assistant.getByRole('region', { name: 'What the checks found' })).toContainText('The pharmacist reads and answers them')
    await expect(assistant.getByRole('button', { name: 'Everything is right' })).toBeHidden()
    await noSidewaysScroll(assistant)

    // The pharmacist sees the allergy, decides, and checks it.
    await pharmacist.goto(`${origin}/pharmacy/counter`)
    await pharmacist.getByLabel('Find a patient or a number').fill(patientName)
    await noSidewaysScroll(pharmacist)
    await pharmacist.getByRole('region', { name: 'Being made ready' }).getByRole('link', { name: new RegExp(patientName) }).click()
    const found = pharmacist.getByRole('region', { name: 'What the checks found' })
    await expect(found).toContainText('Allergic to')
    await expect(pharmacist.getByRole('button', { name: 'Everything is right' })).toBeDisabled()
    await found.getByRole('textbox').fill('The doctor tested it last week: no allergy')
    await found.getByRole('button', { name: 'Save' }).click()
    await pharmacist.screenshot({ path: info.outputPath('bench.png'), fullPage: true })
    await pharmacist.getByRole('button', { name: 'Everything is right' }).click()
    await expect(pharmacist.getByRole('heading', { name: 'Lies ready' })).toBeVisible()

    // The label carries the dose, and nothing else is printed.
    await pharmacist.emulateMedia({ media: 'print' })
    await expect(pharmacist.locator('.medicine-label').first()).toContainText('1 tablet twice a day')
    await expect(pharmacist.locator('.medicine-label')).toHaveCount(2)
    await expect(pharmacist.getByRole('button', { name: 'Hand it out' })).toBeHidden()
    await pharmacist.emulateMedia({ media: 'screen' })

    // The patient reads on the phone that it lies ready, after the day of birth.
    const { address } = await kitRequest<{ address: string }>(pharmacist, `/api/pharmacy/patients/${patient}`)
    await guest.goto(origin + new URL(address).pathname)
    await guest.getByLabel(/^Your day of birth/).fill('1981-05-17')
    await guest.getByRole('button', { name: 'Show my medicines' }).click()
    await expect(guest.getByText('This is not the day of birth that we know.')).toBeVisible()
    await expect(guest.getByText(antibioticName)).toBeHidden()
    await guest.getByLabel(/^Your day of birth/).fill('1980-05-17')
    await guest.getByRole('button', { name: 'Show my medicines' }).click()
    await expect(guest.getByRole('region', { name: 'Lies ready for you' })).toContainText(antibioticName)
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('patient.png'), fullPage: true })

    // Controlled medicines leave only with the pharmacist, and with something that shows who collects them.
    await assistant.reload()
    await expect(assistant.getByText('The pharmacist hands out controlled medicines.')).toBeVisible()
    await pharmacist.getByRole('button', { name: 'Hand it out' }).click()
    const give = pharmacist.getByRole('dialog')
    await give.getByLabel('They know how to take it').check()
    await give.getByLabel('They pay another day').check()
    await give.getByRole('button', { name: 'Handed out' }).click()
    await expect(give.getByText('Write down what they showed, such as a passport.')).toBeVisible()
    await give.getByLabel(/^What did they show/).fill('Passport')
    await give.getByRole('button', { name: 'Handed out' }).click()
    await expect(pharmacist.getByRole('heading', { name: 'Handed out' })).toBeVisible()
    await pharmacist.goto(`${origin}/pharmacy/book/${pain.id}`)
    await expect(pharmacist.getByText('90 in the book')).toBeVisible()
    await pharmacist.getByRole('button', { name: 'Count it' }).click()
    const count = pharmacist.getByRole('dialog')
    await count.getByLabel(/^How many are there/).fill('90')
    await count.getByLabel(/^Who was with you/).fill('Kim')
    await count.getByRole('button', { name: 'Write it in the book' }).click()
    await expect(pharmacist.getByText('Counted, and right')).toBeVisible()
    await noSidewaysScroll(pharmacist)

    // The insurer pays its part.
    await accountant.goto(`${origin}/r/pharmacy.plan/${insurer}`)
    await accountant.getByRole('button', { name: 'Make a claim' }).click()
    await expect(accountant).toHaveURL(/pharmacy\.claim\//)
    const claim = accountant.url().split('/').pop()!
    expect(Number((await values(accountant, 'pharmacy.claim', claim)).total)).toBe(45)
    await kitRequest(accountant, `/api/records/pharmacy.claim/${claim}/actions/send`, 'POST')
    expect((await values(accountant, 'pharmacy.claim', claim)).invoiceId).toBeTruthy()

    // The patient asks for more, and the assistant makes it ready from the counter.
    await guest.reload()
    await guest.getByLabel(/^Your day of birth/).fill('1980-05-17')
    await guest.getByRole('button', { name: 'Show my medicines' }).click()
    await guest.getByRole('button', { name: /^I need more/ }).click()
    await expect(guest.getByRole('status')).toContainText('We make it ready')
    await assistant.goto(`${origin}/pharmacy/counter`)
    await assistant.getByRole('region', { name: 'Patients asked' }).getByRole('listitem').filter({ hasText: patientName }).getByRole('button', { name: 'Make it ready' }).click()
    await expect(assistant).toHaveURL(/pharmacy\/bench\//)
    expect(assistant.url()).not.toContain(fill)
    // Only the medicine that may be repeated.
    await expect(assistant.getByRole('heading', { name: antibioticName })).toBeVisible()
    await expect(assistant.getByRole('heading', { name: painName })).toBeHidden()

    // A fridge that is too warm needs a word about it.
    const fridgeName = unique('Fridge')
    await create(pharmacist, 'pharmacy.fridge', { name: fridgeName, lowest: 2, highest: 8, everyHours: 24 })
    await pharmacist.goto(`${origin}/pharmacy/fridges`)
    await pharmacist.getByRole('button', { name: `Write it down, temperature of ${fridgeName}` }).click()
    const read = pharmacist.getByRole('dialog')
    await read.getByLabel(/^Temperature/).fill('11,5')
    await read.getByLabel(/^It is outside the limits/).fill('Closed the door')
    await read.getByRole('button', { name: 'Save' }).click()
    await expect(pharmacist.getByRole('listitem').filter({ hasText: fridgeName })).toContainText('Outside the limits')
    await noSidewaysScroll(pharmacist)
  } finally {
    for (const p of [pharmacist, assistant, accountant, guest]) await p.context().close()
  }
})
