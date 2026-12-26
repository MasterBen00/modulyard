<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { api } from './documents'

/** Links by which people without an account put files in this folder. */
interface Asked { id: string; label: string; person: string; endsAt: string; stopped: boolean; works: boolean; received: number; most: number }
const props = defineProps<{ id: string }>()
const client = useQueryClient()
const road = computed(() => `${api}/folders/${props.id}/requests`)
// Somebody who may not ask for files gets an error here, and then sees nothing.
const { data } = useQuery({ queryKey: computed(() => ['documents', 'requests', props.id]), queryFn: () => get<Asked[]>(road.value), retry: false })
const refresh = () => client.invalidateQueries({ queryKey: ['documents', 'requests'] })

const soon = () => { const day = new Date(`${today()}T00:00:00Z`); day.setUTCDate(day.getUTCDate() + 14); return day.toISOString().slice(0, 10) }
const form = useForm()
const asking = ref(false)
const wish = ref({ label: '', message: '', most: '10', endsOn: soon() })
const address = ref('')
function start() {
  wish.value = { label: '', message: '', most: '10', endsOn: soon() }
  address.value = ''
  form.fields.value = {}; form.problem.value = ''
  asking.value = true
}
const make = () => form.submit(async () => {
  address.value = (await post<{ url: string }>(road.value, { ...wish.value, most: Number(wish.value.most) || null })).url
  await refresh()
})
const copy = () => attempt(() => navigator.clipboard.writeText(address.value), 'Copied')
async function stop(asked: Asked) { if (await attempt(() => post(`${api}/requests/${asked.id}/stop`), 'The link no longer works')) await refresh() }
const state = (a: Asked) => (a.works ? 'Works' : a.stopped ? 'Stopped' : a.received >= a.most ? 'Complete' : 'Ended')
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Asking for files">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Asking for files</h2><UButton size="sm" color="neutral" variant="outline" @click="start">Ask for files</UButton></div>
    <p v-if="!data.length" class="text-quiet">Send a link to somebody without an account. Their files arrive in this folder, and they see nothing else in it.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="a in data" :key="a.id" class="py-2">
        <p class="flex items-center justify-between gap-2"><span class="min-w-0 truncate font-medium">{{ a.label }}</span><UBadge :color="a.works ? 'success' : 'neutral'" variant="subtle" class="shrink-0 rounded-full">{{ state(a) }}</UBadge></p>
        <p class="text-quiet">{{ a.received }} of {{ a.most }} files. Until {{ formatMoment(a.endsAt) }}. By {{ a.person }}.</p>
        <button v-if="a.works" type="button" class="link mt-1" @click="stop(a)">Stop<span class="sr-only"> asking for {{ a.label }}</span></button>
      </li>
    </ul>
    <ModalDialog v-if="asking" title="Ask for files" @close="asking = false">
      <div v-if="address" class="space-y-4">
        <p>Copy the address now. It is not shown again.</p>
        <div class="flex gap-2"><input class="input min-w-0" readonly :value="address" aria-label="Address to send" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
      </div>
      <form v-else class="space-y-4" novalidate @submit.prevent="make">
        <TextField v-model="wish.label" label="What do you need?" required maxlength="200" help="The other person sees this." :error="form.fields.value.label" />
        <FormField v-slot="x" label="Message" :error="form.fields.value.message"><textarea :id="x.id" v-model="wish.message" class="input min-h-20" rows="3" maxlength="2000" :aria-describedby="x.describedby" /></FormField>
        <TextField v-model="wish.most" label="Most files" required inputmode="numeric" :error="form.fields.value.most" />
        <FormField v-slot="x" label="Works until the end of" required :error="form.fields.value.endsOn"><input :id="x.id" v-model="wish.endsOn" type="date" class="input" :min="today()" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make link</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
