import { expect, test } from 'vitest'
import { Problem } from '../api'
import { useForm } from './form'

test('a refused form says why, and a second try clears it', async () => {
  const form = useForm()
  expect(await form.submit(() => Promise.reject(new Problem('Check the form.', 422, { name: 'Fill this in.' })))).toBe(false)
  expect([form.problem.value, form.fields.value, form.busy.value]).toEqual(['Check the form.', { name: 'Fill this in.' }, false])

  let finish = () => {}
  const second = form.submit(() => new Promise<void>((done) => { finish = done }))
  expect([form.problem.value, form.fields.value, form.busy.value]).toEqual(['', {}, true])
  // A double click sends it once.
  let again = false
  expect(await form.submit(async () => { again = true })).toBe(false)
  expect(again).toBe(false)
  finish()
  expect(await second).toBe(true)
  expect([form.problem.value, form.fields.value, form.busy.value]).toEqual(['', {}, false])
})
