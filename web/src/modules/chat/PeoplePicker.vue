<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { get } from '../../core/api'
import { api, type Person } from './chat'

/** Chooses several people who may use team chat. */
const props = defineProps<{ id: string; describedby?: string; invalid?: boolean; without?: string[] }>()
const chosen = defineModel<Person[]>({ required: true })
const text = ref('')
const options = ref<Person[]>([])
const open = ref(false)
const active = ref(0)
let timer = 0
let asked = 0

async function search() {
  const turn = ++asked
  const found = await get<Person[]>(`${api}/people?search=${encodeURIComponent(text.value)}`).catch(() => [])
  if (turn !== asked) return
  options.value = found.filter((p) => !props.without?.includes(p.id) && !chosen.value.some((c) => c.id === p.id))
  active.value = 0
  open.value = true
}
function typed() { clearTimeout(timer); timer = window.setTimeout(search, 200) }
function pick(person: Person) {
  chosen.value = [...chosen.value, person]
  text.value = ''
  open.value = false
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
  } else if (event.key === 'Backspace' && !text.value) chosen.value = chosen.value.slice(0, -1)
}
function left() { clearTimeout(timer); asked++; open.value = false }
onBeforeUnmount(left)
</script>

<template>
  <div class="relative">
    <ul v-if="chosen.length" class="mb-2 flex flex-wrap gap-1.5" aria-label="Chosen people">
      <li v-for="p in chosen" :key="p.id" class="flex items-center gap-1 rounded-full border border-line bg-raised py-0.5 pr-1 pl-2.5 text-sm">{{ p.name }}<button type="button" class="grid size-5 place-items-center rounded-full hover:bg-panel" :aria-label="`Take ${p.name} away`" @click="chosen = chosen.filter((c) => c.id !== p.id)"><UIcon name="i-lucide-x" class="size-3.5" /></button></li>
    </ul>
    <input :id v-model="text" class="input" type="text" role="combobox" autocomplete="off" placeholder="Type a name" :aria-expanded="open" :aria-controls="`${id}-people`" :aria-activedescendant="open && options.length ? `${id}-people-${active}` : undefined" :aria-invalid="invalid" :aria-describedby="describedby" @input="typed" @focus="text && typed()" @click="search" @keydown="key" @blur="left" />
    <ul v-if="open" :id="`${id}-people`" role="listbox" class="panel absolute z-20 mt-1 max-h-56 w-full overflow-y-auto py-1 text-sm shadow-lg">
      <li v-for="(p, i) in options" :id="`${id}-people-${i}`" :key="p.id" role="option" :aria-selected="i === active" class="flex cursor-pointer items-center gap-2 px-3 py-2" :class="i === active && 'bg-raised'" @mousedown.prevent="pick(p)" @mousemove="active = i"><UAvatar :alt="p.name" size="2xs" />{{ p.name }}</li>
      <li v-if="!options.length" class="px-3 py-2 text-quiet">Nobody found</li>
    </ul>
  </div>
</template>
