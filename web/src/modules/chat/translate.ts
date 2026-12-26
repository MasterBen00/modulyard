import { ref } from 'vue'
import { get, post } from '../../core/api'
import { api } from './chat'

/** Whether the company connected an AI service that this person may use. */
export const mayTranslate = ref(false)
let asked = false
export async function askTranslate() {
  if (asked) return
  asked = true
  await get<{ ready: boolean }>(`${api}/translate`).then((r) => (mayTranslate.value = r.ready)).catch(() => (asked = false))
}

/** The language of the browser, written in English, as that is what the service is asked for. */
export const myLanguage = (code = navigator.language) => new Intl.DisplayNames(['en'], { type: 'language' }).of(code.split('-')[0]!) ?? 'English'
export async function translation(message: string) {
  const language = myLanguage()
  return { language, text: (await post<{ text: string }>(`${api}/messages/${message}/translate`, { language })).text }
}
