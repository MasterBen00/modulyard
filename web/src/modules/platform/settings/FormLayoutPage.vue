<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { put, remove } from '../../../core/api'
import { places, type Place } from '../../../core/records/layout'
import { typesQuery } from '../../../core/records/types'
import FormField from '../../../core/ui/FormField.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'

/** Order, headings, width and hiding of the fields of one form. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const { data } = useQuery(typesQuery)
const key = computed(() => String(route.query.type ?? ''))
const type = computed(() => data.value?.find((t) => t.key === key.value))
const fields = computed(() => type.value?.fields.filter((f) => !['createdAt', 'updatedAt'].includes(f.name)) ?? [])
const list = ref<Place[]>([])
const saved = ref('')
const table = ref<HTMLElement>()
watch([type, () => type.value?.layout], () => { list.value = places(fields.value, type.value?.layout).map((p) => ({ ...p })); saved.value = JSON.stringify(list.value) }, { immediate: true })
const dirty = computed(() => JSON.stringify(list.value) !== saved.value)
const known = (p: Place) => fields.value.find((f) => f.name === p.field)
const always = (p: Place) => ['LINES', 'LONG_TEXT'].includes(known(p)?.kind ?? '')
const title = (p: Place) => p.heading ?? known(p)?.title ?? ''
const moved = ref('')
async function move(from: number, to: number) {
  if (to < 0 || to >= list.value.length || from === to) return
  const one = list.value.splice(from, 1)[0]!
  list.value.splice(to, 0, one)
  moved.value = `${title(one)} is now number ${to + 1} of ${list.value.length}`
  await nextTick()
}
async function step(i: number, by: number) {
  await move(i, i + by)
  // The button moved with its row, so the next press moves the same row again.
  table.value?.querySelectorAll<HTMLElement>(`[data-move="${by}"]`)[i + by]?.focus()
}
const held = ref<number | null>(null)
function over(i: number) {
  if (held.value === null || held.value === i) return
  void move(held.value, i)
  held.value = i
}
const refresh = () => client.invalidateQueries({ queryKey: ['types'] })
const save = async () => { if (await attempt(() => put(`/api/form-layouts/${key.value}`, list.value), 'Form saved')) { saved.value = JSON.stringify(list.value); await refresh() } }
const usual = async () => { if (await attempt(() => remove(`/api/form-layouts/${key.value}`), 'The usual form is back')) await refresh() }
const mayLeave = () => !dirty.value || window.confirm('Leave without saving your changes?')
onBeforeRouteLeave(mayLeave)
const choose = (value: string) => { if (mayLeave()) void router.replace({ query: value ? { type: value } : {} }) }
</script>

<template>
  <PageHeader title="Form layout" note="Put the fields of a form in the order you work in, under headings, and leave out what you never use.">
    <template v-if="type"><UButton v-if="type.layout" color="neutral" variant="outline" @click="usual">Back to the usual form</UButton><UButton :disabled="!dirty" @click="save">Save</UButton></template>
  </PageHeader>
  <div class="max-w-3xl space-y-4">
    <FormField v-slot="f" label="Form"><select :id="f.id" :value="key" class="input" @change="choose(($event.target as HTMLSelectElement).value)"><option value="">Choose…</option><option v-for="t in data" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
    <template v-if="type">
      <p class="sr-only" aria-live="polite">{{ moved }}</p>
      <ol ref="table" class="panel divide-y divide-line overflow-hidden text-sm" aria-label="Fields">
        <li v-for="(p, i) in list" :key="p.field ?? `heading-${i}`" class="flex flex-wrap items-center gap-x-3 gap-y-1 px-3 py-2" :class="[p.heading !== null && 'bg-raised', held === i && 'opacity-50']" :draggable="p.heading === null" @dragstart="held = i" @dragover.prevent="over(i)" @dragend="held = null">
          <UIcon name="i-lucide-grip-vertical" class="size-4 shrink-0 cursor-grab text-quiet" aria-hidden="true" />
          <input v-if="p.heading !== null" v-model="p.heading" class="input min-w-0 flex-1 font-semibold" maxlength="80" aria-label="Heading" />
          <span v-else class="min-w-32 flex-1" :class="p.hidden && 'text-quiet line-through'">{{ title(p) }}<span v-if="known(p)?.required" class="text-quiet">, has to be filled in</span></span>
          <span v-if="p.heading === null" class="order-last flex w-full gap-x-4 pl-7 sm:order-none sm:w-auto sm:pl-0">
            <label v-if="!always(p)" class="flex items-center gap-1.5"><input v-model="p.wide" type="checkbox" />Full width<span class="sr-only">: {{ title(p) }}</span></label>
            <label v-if="!known(p)?.required" class="flex items-center gap-1.5"><input v-model="p.hidden" type="checkbox" />Leave out<span class="sr-only">: {{ title(p) }}</span></label>
          </span>
          <span class="flex shrink-0">
            <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-up" data-move="-1" :aria-disabled="i === 0" :aria-label="`Move ${title(p)} up`" @click="step(i, -1)" />
            <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-down" data-move="1" :aria-disabled="i === list.length - 1" :aria-label="`Move ${title(p)} down`" @click="step(i, 1)" />
            <UButton v-if="p.heading !== null" size="sm" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove heading ${title(p)}`" @click="list.splice(i, 1)" />
          </span>
        </li>
      </ol>
      <UButton color="neutral" variant="outline" icon="i-lucide-heading" @click="list.unshift({ heading: 'New heading', field: null, wide: false, hidden: false })">Add heading</UButton>
      <p class="text-sm text-quiet">Leaving a field out only tidies the form. It still appears in lists, exports and reports. Use roles to keep something from people.</p>
    </template>
  </div>
</template>
