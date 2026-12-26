<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { post, put } from '../../core/api'
import { formatDate } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { Rec } from '../../core/records/types'
import { api, useRefresh } from './documents'

/** Details that the AI helper read out of the file. Only what has a tick is taken over. */
const props = defineProps<{ record: Rec }>()
const emit = defineEmits<{ close: [] }>()
interface Suggested { name: string | null; typeId: string | null; typeName: string | null; tags: string[] | null; expiresOn: string | null; note: string | null }
interface Line { field: string; title: string; now: string; next: string; value: unknown; use: boolean }
const refresh = useRefresh()
const { busy, problem, submit } = useForm()
const lines = ref<Line[]>()
const saving = reactive(useForm())
const text = (v: unknown) => (Array.isArray(v) ? v.join(', ') : typeof v === 'string' ? v : '')
onMounted(() => submit(async () => {
  const s = await post<Suggested>(`${api}/${props.record.id}/suggestions`)
  const v = props.record.values
  const all: Omit<Line, 'use'>[] = [
    { field: 'name', title: 'Name', now: text(v.name), next: s.name ?? '', value: s.name },
    { field: 'typeId', title: 'Type', now: props.record.labels?.typeId ?? '', next: s.typeName ?? '', value: s.typeId },
    { field: 'tags', title: 'Tags', now: text(v.tags), next: text(s.tags), value: s.tags },
    { field: 'expiresOn', title: 'Expires on', now: v.expiresOn ? formatDate(v.expiresOn as string) : '', next: s.expiresOn ? formatDate(s.expiresOn) : '', value: s.expiresOn },
    { field: 'note', title: 'Note', now: text(v.note), next: s.note ?? '', value: s.note },
  ]
  lines.value = all.filter((l) => l.next && l.next !== l.now).map((l) => ({ ...l, use: false }))
}))
async function save() {
  const values = Object.fromEntries(lines.value!.filter((l) => l.use).map((l) => [l.field, l.value]))
  if (!(await saving.submit(() => put(`/api/records/documents.document/${props.record.id}`, { version: props.record.version, values })))) return
  toast('Details saved')
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog title="Suggested details" @close="emit('close')">
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <div v-else-if="busy || !lines" role="status" class="flex items-center gap-3 text-sm text-quiet"><UIcon name="i-lucide-loader-circle" class="size-4 animate-spin" />Reading the file. This can take a minute.</div>
    <p v-else-if="!lines.length" class="text-sm">Nothing to add. The details fit the file already.</p>
    <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p>An AI read this file and can be wrong. Tick what is right.</p>
      <ul class="divide-y divide-line rounded-lg border border-line"><li v-for="l in lines" :key="l.field"><label class="flex gap-3 px-3 py-2.5"><input v-model="l.use" type="checkbox" class="mt-0.5 size-4 shrink-0 accent-brand" />
        <span class="min-w-0"><span class="text-quiet">{{ l.title }}</span><span class="block font-medium break-words">{{ l.next }}</span><span v-if="l.now" class="block break-words text-quiet">Now: {{ l.now }}</span></span></label></li></ul>
      <p v-if="saving.problem" role="alert" class="text-bad">{{ saving.problem }}</p>
      <UButton type="submit" :loading="saving.busy" :disabled="!lines.some((l) => l.use)">Take these over</UButton>
    </form>
  </ModalDialog>
</template>
