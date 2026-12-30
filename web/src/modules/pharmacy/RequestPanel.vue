<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/pharmacy/requests/${props.record.id}`
const text = ref('')
const form = useForm()
const refresh = () => Promise.all(['pharmacy', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const prepare = () => attempt(async () => { const { id } = await post<{ id: string }>(`${path}/prepare`); await refresh(); await router.push(`/pharmacy/bench/${id}`) })
async function answer() {
  if (!(await form.submit(() => post(`${path}/answer`, { text: text.value })))) return
  toast('The patient reads it on their page')
  await refresh()
}
</script>

<template>
  <section class="panel space-y-4 p-4 text-sm" aria-label="Your answer"><h2 class="font-semibold">{{ record.values.state === 'NEW' ? 'Your answer' : 'Done' }}</h2>
    <template v-if="record.values.state === 'NEW' && type.canEdit && !record.archived"><UButton v-if="record.values.prescriptionId" size="sm" icon="i-lucide-shopping-bag" @click="prepare">Make it ready</UButton>
      <form class="space-y-3" novalidate @submit.prevent="answer"><label class="block"><span class="mb-1 block text-quiet">{{ record.values.prescriptionId ? 'Or write to them' : 'They read it on their page' }}</span><textarea v-model="text" class="input min-h-24" maxlength="2000" /></label><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.text ?? form.problem.value }}</p><UButton type="submit" size="sm" color="neutral" variant="outline" :loading="form.busy.value">Send the answer</UButton></form></template>
    <UButton v-if="record.values.fillId" size="sm" icon="i-lucide-store" :to="`/pharmacy/bench/${record.values.fillId}`">It is at the counter</UButton>
  </section>
</template>
