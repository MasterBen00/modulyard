<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'
import { STATES, type Named } from './kit'
import { useSide } from './side'

/** Who comes, and afterwards who was there and how long. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/charity/shifts/${props.record.id}`
interface View { people: { id: string; volunteer: string; name: string; phone: string | null; state: string; hours: string | null }[]; free: Named[]; canEdit: boolean; started: boolean; planned: string }
const { data: s, refresh } = useSide<View>('charity.shift', props.record.id, path)
const chosen = ref('')
const busy = ref(false)
const hours = ref<Record<string, string>>({})
async function change(work: () => Promise<unknown>) {
  busy.value = true
  await attempt(work)
  busy.value = false
  await refresh()
}
const add = () => change(async () => { await post(`${path}/people/${chosen.value}`); chosen.value = '' })
const came = (id: string, yes: boolean) => change(() => post(`${path}/signups/${id}`, { came: yes, hours: yes ? Number((hours.value[id] ?? s.value!.planned).replace(',', '.')) : null }))
</script>

<template>
  <section v-if="s" class="panel space-y-4 p-4 text-sm" aria-label="Who helps"><div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Who helps</h2><p :class="Number(record.values.coming) < Number(record.values.needed) && 'font-medium text-warning'">{{ record.values.coming }} of {{ record.values.needed }}</p></div>
    <p v-if="!s.people.length" class="text-quiet">Nobody yet.</p>
    <ul v-else class="divide-y divide-line"><li v-for="p in s.people" :key="p.id" class="space-y-2 py-2.5"><p class="flex items-start justify-between gap-3"><span class="min-w-0"><RouterLink :to="`/r/charity.volunteer/${p.volunteer}`" class="link inline-block min-h-6 break-words">{{ p.name }}</RouterLink><a v-if="p.phone" :href="`tel:${p.phone}`" class="block min-h-6 text-quiet">{{ p.phone }}</a></span><span class="shrink-0 text-quiet">{{ STATES[p.state] }}{{ p.hours && Number(p.hours) ? `, ${Number(p.hours)} h` : '' }}</span></p>
      <p v-if="s.canEdit && s.started && p.state !== 'CANCELLED'" class="flex flex-wrap items-center gap-2"><input v-model="hours[p.id]" class="input w-20" inputmode="decimal" :placeholder="String(Number(s.planned))" :aria-label="`Hours of ${p.name}`"><UButton size="sm" color="neutral" variant="outline" :disabled="busy" @click="came(p.id, true)">Was here</UButton><UButton size="sm" color="neutral" variant="ghost" :disabled="busy" @click="came(p.id, false)">Did not come</UButton></p>
      <button v-else-if="s.canEdit && record.values.state === 'OPEN' && p.state === 'COMING'" type="button" class="link" :disabled="busy" @click="change(() => post(`${path}/people/${p.volunteer}/remove`))">Take off</button></li></ul>
    <form v-if="s.free.length" class="flex gap-2 border-t border-line pt-3" @submit.prevent="add"><select v-model="chosen" class="input min-w-0 flex-1" aria-label="Volunteer"><option value="">Who else can help?</option><option v-for="f in s.free" :key="f.id" :value="f.id">{{ f.name }}</option></select><UButton type="submit" size="sm" :disabled="!chosen" :loading="busy">Add</UButton></form></section>
</template>
