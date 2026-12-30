<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { many, typed, type Fridge } from './kit'

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['pharmacy', 'fridges'], queryFn: () => get<Fridge[]>('/api/pharmacy/fridges') })
const reading = ref<Fridge | null>(null)
const past = ref<Fridge | null>(null)
const { data: readings } = useQuery({ queryKey: computed(() => ['pharmacy', 'readings', past.value?.id]), enabled: computed(() => !!past.value), queryFn: () => get<{ id: string; at: string; degrees: string; good: boolean; note: string | null; person: string | null }[]>(`/api/pharmacy/fridges/${past.value!.id}/readings`) })
const degrees = ref('')
const note = ref('')
const form = useForm()
const outside = computed(() => { const n = typed(degrees.value); return n !== null && !!reading.value && (n < Number(reading.value.lowest) || n > Number(reading.value.highest)) })
const show = (f: Fridge) => { form.problem.value = ''; form.fields.value = {}; degrees.value = note.value = ''; reading.value = f }
async function save() {
  if (!(await form.submit(() => post(`/api/pharmacy/fridges/${reading.value!.id}/readings`, { degrees: typed(degrees.value), note: note.value })))) return
  toast('Written down')
  reading.value = null
  await client.invalidateQueries({ queryKey: ['pharmacy'] })
}
</script>

<template>
  <PageHeader title="Temperatures"><UButton v-if="can('pharmacy.fridge.create')" color="neutral" variant="outline" icon="i-lucide-plus" to="/r/pharmacy.fridge/new">New fridge</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.length" class="panel max-w-2xl p-6 text-sm text-quiet">No fridge yet. Add one with its lowest and highest temperature.</p>
  <ul v-else class="grid grid-cols-1 gap-4 text-sm md:grid-cols-2 xl:grid-cols-3"><li v-for="f in data" :key="f.id" class="panel space-y-3 p-5"><h2 class="text-base font-semibold">{{ f.name }}</h2><p v-if="f.degrees !== null" class="text-3xl font-semibold tabular-nums" :class="f.good === false && 'text-bad'">{{ formatNumber(f.degrees) }} °C</p>
    <p class="text-quiet">{{ f.at ? `${formatMoment(f.at)}. ` : 'Not read yet. ' }}Should be {{ formatNumber(f.lowest) }} to {{ formatNumber(f.highest) }} °C.</p><p v-if="f.late" class="text-bad">Read it now. It is wanted every {{ many(f.everyHours, 'hour') }}.</p><p v-else-if="f.good === false" class="text-bad">Outside the limits. Read it again.</p>
    <div class="flex flex-wrap items-center gap-4"><UButton size="sm" icon="i-lucide-thermometer" :aria-label="`Write down the temperature of ${f.name}`" @click="show(f)">Write it down</UButton><button type="button" class="link" @click="past = f">Earlier</button></div></li></ul>
  <ModalDialog v-if="reading" :title="reading.name" @close="reading = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="save"><TextField v-model="degrees" label="Temperature, in °C" inputmode="text" required :error="form.fields.value.degrees" /><TextField v-if="outside || form.fields.value.note" v-model="note" label="It is outside the limits. What did you do?" required maxlength="1000" :error="form.fields.value.note" />
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
  <ModalDialog v-if="past" :title="`Earlier: ${past.name}`" @close="past = null"><p v-if="readings && !readings.length" class="text-sm text-quiet">Nothing yet.</p><ul class="divide-y divide-line text-sm"><li v-for="r in readings" :key="r.id" class="py-2"><span class="flex justify-between gap-3"><span>{{ formatMoment(r.at) }}</span><span class="font-medium tabular-nums" :class="!r.good && 'text-bad'">{{ formatNumber(r.degrees) }} °C</span></span><span class="text-quiet">{{ [r.person, r.note].filter(Boolean).join(': ') }}</span></li></ul></ModalDialog>
</template>
