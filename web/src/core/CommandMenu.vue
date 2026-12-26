<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { post } from './api'
import { iconOf, type Section } from './menu'
import type { RecordType } from './records/types'
import { titleOnly } from './ui/dialog'

const props = defineProps<{ sections: Section[]; types: RecordType[] }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const text = ref('')
const loading = ref(false)
const hits = ref<{ type: string; typeTitle: string; id: string; name: string }[]>([])
let timer = 0
let turn = 0
watch(text, () => {
  clearTimeout(timer)
  const mine = ++turn
  loading.value = text.value.trim().length > 1
  if (!loading.value) return void (hits.value = [])
  timer = window.setTimeout(async () => {
    const found = await post<typeof hits.value>('/api/search', { text: text.value }).catch(() => [])
    if (mine !== turn) return
    hits.value = found
    loading.value = false
  }, 200)
})
const go = (to: string) => () => { emit('close'); void router.push(to) }
const groups = computed(() => [
  { id: 'pages', label: 'Pages', items: props.sections.flatMap((s) => s.links.map((l) => ({ label: l.title, suffix: s.title, icon: l.icon, onSelect: go(l.to) }))) },
  { id: 'records', label: 'Records', ignoreFilter: true, items: hits.value.map((h) => ({ label: h.name, suffix: h.typeTitle, icon: iconOf(h.type), onSelect: go(`/r/${h.type}/${h.id}`) })) },
  { id: 'add', label: 'Add', items: props.types.filter((t) => t.canCreate).map((t) => ({ label: `Add ${t.title.toLowerCase()}`, icon: 'i-lucide-plus', onSelect: go(`/r/${t.key}/new`) })) },
])
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <UModal open title="Search" :content="titleOnly" :ui="{ content: 'max-w-xl' }" @update:open="$event || emit('close')">
    <template #content><UCommandPalette v-model:search-term="text" :groups :loading close placeholder="Search records and pages" class="h-96" @update:open="emit('close')" /></template>
  </UModal>
</template>
