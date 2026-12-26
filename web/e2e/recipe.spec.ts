import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('the recipe writes the label', async ({ page }, info) => {
  await page.goto('/')
  const unit = await page.evaluate(async () => ((await (await fetch('/api/records/catalogue.unit/options?search=')).json()) as { id: string }[])[0]!.id)
  const item = (name: string) => create(page, 'catalogue.item', { name: unique(name), kind: 'GOODS', unitId: unit, state: 'ACTIVE' })
  const [flour, water, bread] = [await item('Flour'), await item('Water'), await item('Bread')]
  await create(page, 'manufacturing.ingredient', { itemId: flour, label: 'Wheat flour', grams: 1000, allergens: ['Gluten'], fat: 1, carbohydrate: 70, sugars: 1, protein: 10 })
  const list = await create(page, 'manufacturing.material_list', { itemId: bread, makes: 10, batchMost: 20, keepsDays: 3, lines: [{ itemId: water, quantity: 4 }, { itemId: flour, quantity: 6 }] })
  await page.goto(`/r/manufacturing.material_list/${list}`)
  const panel = page.getByRole('region', { name: 'On the label' })
  await expect(panel).toContainText('Not complete')
  await create(page, 'manufacturing.ingredient', { itemId: water, label: 'Water', grams: 1000, salt: 0 })
  await create(page, 'manufacturing.ingredient', { itemId: bread, label: 'Bread', grams: 900 })
  await page.reload()
  await expect(panel).toContainText('931 kJ / 219 kcal')
  await expect(panel).toContainText('Contains Gluten')
  await noSidewaysScroll(page)
  await panel.scrollIntoViewIfNeeded()
  await page.screenshot({ path: `test-results/shots/recipe-${info.project.name}.png` })
})
