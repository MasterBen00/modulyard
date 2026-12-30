<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { get } from '../api'

const props = defineProps<{ id?: string; linkTo: string; where?: string | null; label?: string; disabled?: boolean; invalid?: boolean; describedby?: string; name?: string; placeholder?: string }>()
const model = defineModel<string | null>({ required: true })
const emit = defineEmits<{ picked: [option: { id: string; label: string } | null] }>()

const text = ref(props.label ?? '')
const chosen = ref(props.label ?? '')
const options = ref<{ id: string; label: string }[]>([])
const open = ref(false)
const active = ref(0)
const list = `${props.id ?? 'link'}-options`
let timer = 0
let asked = 0

// A page that knows only which one was chosen still shows its name.
onMounted(async () => {
  if (!model.value || props.label !== undefined) return
  const asked = model.value
  try {
    const { record } = await get<{ record: { values: Record<string, unknown> } }>(`/api/records/${props.linkTo}/${asked}`)
    if (model.value === asked && !text.value) text.value = chosen.value = String(record.values.name ?? '')
  } catch { /* Without its name it can still be changed. */ }
})
watch(() => props.label, (label) => { text.value = chosen.value = label ?? '' })

async function search() {
  const turn = ++asked
  const typed = text.value === chosen.value ? '' : text.value
  try {
    const found = await get<{ id: string; label: string }[]>(`/api/records/${props.linkTo}/options?search=${encodeURIComponent(typed)}${props.where ? `&where=${encodeURIComponent(props.where)}` : ''}`)
    if (turn !== asked) return
    options.value = found
    active.value = 0
    open.value = true
  } catch {
    options.value = []
  }
}
function typed() {
  clearTimeout(timer)
  timer = window.setTimeout(search, 200)
}
function pick(option: { id: string; label: string } | null) {
  model.value = option?.id ?? null
  text.value = chosen.value = option?.label ?? ''
  open.value = false
  emit('picked', option)
}
function key(event: KeyboardEvent) {
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    if (!open.value) return void search()
    active.value = (active.value + (event.key === 'ArrowDown' ? 1 : -1) + options.value.length) % Math.max(options.value.length, 1)
  } else if (event.key === 'Enter' && open.value && options.value[active.value]) {
    event.preventDefault()
    pick(options.value[active.value]!)
  } else if (event.key === 'Escape' && open.value) {
    event.preventDefault()
    event.stopPropagation()
    open.value = false
    text.value = chosen.value
  }
}
function left() {
  clearTimeout(timer)
  asked++
  open.value = false
  if (text.value.trim() === '' && model.value) pick(null)
  else text.value = chosen.value
}
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <div class="relative">
    <input
      :id v-model="text" class="input" type="text" role="combobox" autocomplete="off" 
      :placeholder="placeholder ?? 'Type to search'" :aria-label="name"
      :aria-expanded="open" :aria-controls="list" :aria-activedescendant="open && options.length ? `${list}-${active}` : undefined"
      :aria-invalid="invalid" :aria-describedby="describedby" :disabled @input="typed" @click="search" @keydown="key" @blur="left"
    />
    <ul v-if="open" :id="list" role="listbox" class="panel absolute z-20 mt-1 max-h-64 w-full min-w-48 overflow-y-auto py-1 text-sm shadow-lg">
      <li
        v-for="(option, i) in options" :id="`${list}-${i}`" :key="option.id" role="option" :aria-selected="i === active"
        class="cursor-pointer px-3 py-2" :class="i === active && 'bg-raised'" @mousedown.prevent="pick(option)" @mousemove="active = i"
      >{{ option.label }}</li>
      <li v-if="!options.length" class="px-3 py-2 text-quiet">Nothing found</li>
    </ul>
  </div>
</template>
