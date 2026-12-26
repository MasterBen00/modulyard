import { ref } from 'vue'
import { Problem } from '../api'

/** Keeps track of sending a form and of what the server says about each field. */
export function useForm() {
  const busy = ref(false)
  const problem = ref('')
  const fields = ref<Record<string, string>>({})

  async function submit(work: () => Promise<unknown>): Promise<boolean> {
    if (busy.value) return false
    busy.value = true
    problem.value = ''
    fields.value = {}
    try {
      await work()
      return true
    } catch (error) {
      problem.value = error instanceof Error ? error.message : 'Something went wrong.'
      if (error instanceof Problem) fields.value = error.fields
      return false
    } finally {
      busy.value = false
    }
  }
  return { busy, problem, fields, submit }
}
