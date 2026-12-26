<script setup lang="ts">
import { computed, ref } from 'vue'
import { put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './times'

/** The whole week at a glance, and one form to fill it in. */
interface Line { weekday: string; opens: string; closes: string }
const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const form = useForm()
const names = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
const hours = computed(() => (props.record.values.hours ?? []) as Line[])
const of = (day: string) => hours.value.filter((h) => h.weekday === day.toUpperCase()).sort((a, b) => a.opens.localeCompare(b.opens))
const editing = ref(false)
const week = ref<{ name: string; times: { opens: string; closes: string }[] }[]>([])
function edit() {
  week.value = names.map((name) => ({ name, times: of(name).map((h) => ({ opens: h.opens, closes: h.closes })) }))
  form.problem.value = ''
  editing.value = true
}
const add = (day: (typeof week.value)[number]) => day.times.push(day.times.length ? { opens: day.times.at(-1)!.closes, closes: '18:00' } : { opens: '09:00', closes: '17:00' })
const copy = () => { for (const day of week.value.slice(1, 5)) day.times = week.value[0]!.times.map((t) => ({ ...t })) }
async function save() {
  const lines = week.value.flatMap((d) => d.times.map((t) => ({ weekday: d.name.toUpperCase(), ...t })))
  if (!(await form.submit(() => put(`/api/records/${props.type.key}/${props.record.id}`, { version: props.record.version, values: { hours: lines } })))) return
  toast('Saved')
  await refresh()
  editing.value = false
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="The week">
    <h2 class="font-semibold">The week</h2>
    <dl class="mt-2 divide-y divide-line"><div v-for="n in names" :key="n" class="flex justify-between gap-3 py-1.5"><dt>{{ n }}</dt><dd class="text-right tabular-nums" :class="!of(n).length && 'text-quiet'"><span v-for="h in of(n)" :key="h.opens" class="block">{{ h.opens }} to {{ h.closes }}</span><template v-if="!of(n).length">Closed</template></dd></div></dl>
    <UButton v-if="type.canEdit && !record.archived" class="mt-3" color="neutral" variant="outline" icon="i-lucide-pencil" @click="edit">Change the week</UButton>
  </section>
  <ModalDialog v-if="editing" title="Open hours in the week" @close="editing = false">
    <form novalidate @submit.prevent="save">
      <div class="divide-y divide-line">
        <fieldset v-for="day in week" :key="day.name" class="flex flex-wrap items-start gap-x-3 gap-y-2 py-2.5 text-sm">
          <legend class="sr-only">{{ day.name }}</legend>
          <span class="w-24 pt-2 font-medium" aria-hidden="true">{{ day.name }}</span>
          <div class="min-w-0 flex-1 space-y-2">
            <p v-if="!day.times.length" class="pt-2 text-quiet">Closed</p>
            <div v-for="(t, i) in day.times" :key="i" class="flex items-center gap-1.5"><input v-model="t.opens" class="input w-19 px-2! text-center tabular-nums" inputmode="numeric" maxlength="5" :aria-label="`${day.name}, from`" /><span class="text-quiet">to</span><input v-model="t.closes" class="input w-19 px-2! text-center tabular-nums" inputmode="numeric" maxlength="5" :aria-label="`${day.name}, to`" /><UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove ${day.name}, ${t.opens} to ${t.closes}`" @click="day.times.splice(i, 1)" /></div>
          </div>
          <UButton color="neutral" variant="ghost" icon="i-lucide-plus" :aria-label="`Add hours on ${day.name}`" @click="add(day)" />
        </fieldset>
      </div>
      <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ Object.values(form.fields.value)[0] ?? form.problem.value }}</p>
      <div class="mt-4 flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value">Save</UButton><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Monday to Friday like Monday</UButton></div>
    </form>
  </ModalDialog>
</template>
