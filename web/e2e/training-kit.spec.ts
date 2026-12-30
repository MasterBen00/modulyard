import { expect, test, type Page } from '@playwright/test'
import { companyTimeZone, create, dayAhead, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

test('Trainer reissues a mandatory course and keeps the original learner evidence', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const staff: Page[] = []
  try {
    const learnerName = unique('Primary learner')
    const otherName = unique('Second learner')
    for (const [role, name] of [['Trainer', 'Trainer'], ['Learner', learnerName], ['Learner', otherName]] as const)
      staff.push(await inviteIntoKit(page, browser, info.project.use, role, name))
    const [trainer, learner, other] = staff as [Page, Page, Page]
    const title = unique('Safety policy')
    const course = await create(trainer, 'learning.course', { name: title })
    const path = `/api/m/learning/courses/${course}`
    const zone = await companyTimeZone(trainer)
    const publish = async (title: string, saved: number) => {
      const key = crypto.randomUUID()
      const draft = await kitRequest<{ saved: number }>(trainer, path, 'PUT', { saved, content: { sections: [
        { key: crypto.randomUUID(), title: 'Policy', lessons: [{ key, kind: 'PAGE', title, required: true,
          blocks: [{ type: 'TEXT', text: `Read the ${title}` }] }] },
      ] } })
      await kitRequest(trainer, `${path}/publish`, 'POST', { saved: draft.saved })
      return key
    }
    await publish('Original policy', 1)
    await trainer.goto(`${origin}/r/learning.course/${course}`)
    const register = trainer.getByRole('region', { name: 'Mandatory learning' })
    await register.getByLabel('Staff role').selectOption({ label: 'Learner' })
    await register.getByLabel('Deadline').fill(dayAhead(4, zone))
    await register.getByLabel('Renew after (days)').fill('365')
    await register.getByRole('button', { name: 'Publish requirement for version 1' }).click()
    await expect(register.getByRole('button', { name: 'Learner · Version 1' })).toBeVisible()
    await expect(register.getByRole('list', { name: 'Learner evidence' })).toContainText(learnerName)
    await expect(register.getByRole('list', { name: 'Learner evidence' })).toContainText(otherName)
    await noSidewaysScroll(trainer)

    await learner.goto(`${origin}/learning/my`)
    const personal = learner.getByRole('region', { name: 'Mandatory learning' })
    const first = personal.getByRole('link', { name: `${title} · Version 1` })
    await expect(first).toBeVisible()
    await expect(personal).toContainText('Outstanding')
    await learner.getByRole('link', { name: `Start ${title}` }).click()
    await expect(learner.getByRole('heading', { name: 'Original policy' })).toBeVisible()
    await learner.getByRole('button', { name: 'Done', exact: true }).click()
    await learner.goto(`${origin}/learning/my`)
    await expect(personal).toContainText('Complete')
    await expect(personal).toContainText('Renew by')
    await kitRequest(learner, `${path}/requirements`, 'GET', undefined, 403)

    const editor = await kitRequest<{ saved: number }>(trainer, path)
    await publish('Revised policy', editor.saved)
    await trainer.reload()
    await register.getByLabel('Staff role').selectOption({ label: 'Learner' })
    await register.getByLabel('Deadline').fill(dayAhead(8, zone))
    await register.getByRole('button', { name: 'Publish requirement for version 2' }).click()
    await expect(register.getByRole('button', { name: 'Learner · Version 2' })).toBeVisible()
    await register.getByRole('button', { name: 'Learner · Version 1' }).click()
    const audit = register.getByRole('list', { name: 'Learner evidence' })
    await expect(audit).toContainText('Renew by')
    await audit.getByRole('listitem').filter({ hasText: otherName }).getByRole('button', { name: 'Record exemption' }).click()
    const dialog = trainer.getByRole('dialog')
    await dialog.getByLabel('Reason').fill('Equivalent certified workshop')
    await dialog.getByRole('button', { name: 'Approve exemption' }).click()
    await expect(audit).toContainText('Equivalent certified workshop')
    await other.goto(`${origin}/learning/my`)
    const otherRequirements = other.getByRole('region', { name: 'Mandatory learning' })
    await expect(otherRequirements).toContainText('Exempt')
    await expect(otherRequirements).toContainText('Outstanding')

    await learner.reload()
    await expect(personal.getByRole('link', { name: `${title} · Version 2` })).toBeVisible()
    await expect(first).toBeVisible()
    await expect(personal).toContainText('Complete')
    await noSidewaysScroll(learner)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})
