import { shallowRef } from 'vue'

/** Set by the app when it starts; see ToastList. */
export const shower = shallowRef<(text: string, bad: boolean) => void>(() => {})

/** A short message in the corner. Problems stay longer than good news. */
export const toast = (text: string, bad = false) => shower.value(text, bad)

/** Runs something and shows its problem, if any. @returns whether it worked */
export async function attempt(work: () => Promise<unknown>, done?: string): Promise<boolean> {
  try {
    await work()
    if (done) toast(done)
    return true
  } catch (error) {
    toast(error instanceof Error ? error.message : 'Something went wrong.', true)
    return false
  }
}
