<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import { api, signKinds, type SignBox } from './documents'

/** Puts the places to sign on the pages. Click on a page to add one, drag it or use the arrow keys to move it. */
const props = defineProps<{ id: string; people: { name: string; email: string }[] }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
type Size = 'x' | 'y' | 'width' | 'height'
const { data, error } = useQuery({ queryKey: ['sign-fields', props.id], queryFn: () => get<{ pages: number; fields: (Omit<SignBox, Size> & Record<Size, string>)[] }>(`${api}/signings/${props.id}/fields`), retry: false, refetchOnWindowFocus: false })
const fields = ref<SignBox[]>([])
watch(data, (d) => { if (d) fields.value = d.fields.map((f) => ({ ...f, x: Number(f.x), y: Number(f.y), width: Number(f.width), height: Number(f.height) })) }, { immediate: true })
const page = ref(1)
const who = ref(props.people[0]?.email.toLowerCase() ?? '')
const kind = ref<SignBox['kind']>('SIGNATURE')
const chosen = ref<SignBox | null>(null)
const colours = ['border-brand bg-brand/15', 'border-orange-600 bg-orange-500/15', 'border-emerald-700 bg-emerald-500/15', 'border-fuchsia-700 bg-fuchsia-500/15']
const colour = (email: string) => colours[Math.max(0, props.people.findIndex((p) => p.email.toLowerCase() === email)) % colours.length]
const nameOf = (email: string) => props.people.find((p) => p.email.toLowerCase() === email)?.name ?? email
const here = computed(() => fields.value.filter((f) => f.page === page.value))
const sizes = { SIGNATURE: [0.28, 0.06], NAME: [0.25, 0.025], DATE: [0.16, 0.025], TEXT: [0.3, 0.025], TICK: [0.03, 0.022] } as const
const within = (f: SignBox) => { f.x = Math.min(Math.max(0, f.x), 1 - f.width); f.y = Math.min(Math.max(0, f.y), 1 - f.height) }
const sheet = ref<HTMLElement | null>(null)
function spot(e: MouseEvent) {
  const box = sheet.value!.getBoundingClientRect()
  return { x: (e.clientX - box.left) / box.width, y: (e.clientY - box.top) / box.height }
}
function place(at: { x: number; y: number }) {
  const [width, height] = sizes[kind.value]
  const f: SignBox = { email: who.value, kind: kind.value, label: null, needed: true, page: page.value, x: at.x - width / 2, y: at.y - height / 2, width, height }
  within(f)
  fields.value.push(f)
  chosen.value = fields.value.at(-1)!
}
let grip: { x: number; y: number } | null = null
function down(e: PointerEvent, f: SignBox) {
  chosen.value = f
  const at = spot(e)
  grip = { x: at.x - f.x, y: at.y - f.y }
  ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
}
function move(e: PointerEvent, f: SignBox) {
  if (!grip) return
  const at = spot(e)
  f.x = at.x - grip.x
  f.y = at.y - grip.y
  within(f)
}
function key(e: KeyboardEvent, f: SignBox) {
  const step = ({ ArrowLeft: [-0.005, 0], ArrowRight: [0.005, 0], ArrowUp: [0, -0.005], ArrowDown: [0, 0.005] } as Record<string, [number, number]>)[e.key]
  if (e.key === 'Delete') return removeField(f)
  if (!step) return
  e.preventDefault()
  f.x += step[0]
  f.y += step[1]
  within(f)
}
function removeField(f: SignBox) {
  fields.value = fields.value.filter((x) => x !== f)
  chosen.value = null
}
const busy = ref(false)
async function save() {
  busy.value = true
  const worked = await attempt(() => put(`${api}/signings/${props.id}/fields`, { fields: fields.value }), 'Fields saved')
  busy.value = false
  if (!worked) return
  await Promise.all([client.invalidateQueries({ queryKey: ['sign-fields', props.id] }), client.invalidateQueries({ queryKey: ['side'] })])
  emit('close')
}
</script>

<template>
  <ModalDialog title="Fields on the pages" wide @close="emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-96 w-full" aria-label="Loading" />
    <p v-else-if="!data.pages" class="text-sm">This file has no pages to put fields on yet. Use a PDF, or wait until the preview of an office file is ready.</p>
    <div v-else class="space-y-4 text-sm">
      <p class="text-quiet">Choose who and what, then click on the page. Drag a field to move it, or use the arrow keys.</p>
      <div class="flex flex-wrap items-end gap-3">
        <label class="block"><span class="mb-1 block font-medium">Who</span><select v-model="who" class="input" aria-label="Who"><option v-for="p in people" :key="p.email" :value="p.email.toLowerCase()">{{ p.name }}</option></select></label>
        <label class="block"><span class="mb-1 block font-medium">What</span><select v-model="kind" class="input" aria-label="What"><option v-for="(name, k) in signKinds" :key="k" :value="k">{{ name }}</option></select></label>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="place({ x: 0.5, y: 0.5 })">Add in the middle</UButton>
        <div class="ml-auto flex items-center gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Page before" :disabled="page === 1" @click="page--" /><span>Page {{ page }} of {{ data.pages }}</span><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Next page" :disabled="page === data.pages" @click="page++" /></div>
      </div>
      <div v-if="chosen" class="flex flex-wrap items-end gap-3 rounded-lg border border-line p-3">
        <p class="min-w-40 font-medium">{{ signKinds[chosen.kind] }} of {{ nameOf(chosen.email) }}</p>
        <template v-if="chosen.kind === 'TEXT' || chosen.kind === 'TICK'"><label class="block grow"><span class="mb-1 block">What to fill in, such as job title</span><input v-model="chosen.label" class="input" maxlength="200" /></label><label class="flex items-center gap-2 py-2"><input v-model="chosen.needed" type="checkbox" class="accent-brand" />Needed</label></template>
        <UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" @click="removeField(chosen)">Remove</UButton>
      </div>
      <div ref="sheet" class="relative mx-auto w-full max-w-2xl border border-line bg-white select-none">
        <img :src="`${api}/signings/${id}/pages/${page}`" :alt="`Page ${page}`" class="block min-h-40 w-full cursor-crosshair" draggable="false" @click="place(spot($event))" />
        <button
          v-for="(f, i) in here" :key="i" type="button" class="absolute flex flex-col items-start touch-none overflow-hidden rounded border-2 px-1 text-left text-xs leading-tight text-neutral-900" :class="[colour(f.email), chosen === f ? 'ring-2 ring-brand' : '']"
          :style="{ left: `${f.x * 100}%`, top: `${f.y * 100}%`, width: `${f.width * 100}%`, height: `${f.height * 100}%` }" :aria-label="`${signKinds[f.kind]} of ${nameOf(f.email)}`"
          @pointerdown="down($event, f)" @pointermove="move($event, f)" @pointerup="grip = null" @pointercancel="grip = null" @focus="chosen = f" @keydown="key($event, f)"
        >{{ f.label ?? signKinds[f.kind] }}</button>
      </div>
      <UButton :loading="busy" @click="save">Save fields</UButton>
    </div>
  </ModalDialog>
</template>
