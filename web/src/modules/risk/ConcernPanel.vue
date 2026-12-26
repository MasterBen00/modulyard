<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Writing with somebody whose name may be unknown. They read this with their code. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { messages: { mine: boolean; person: string | null; text: string; at: string }[]; mayAnswer: boolean }
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['concern', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/risk/concerns/${props.record.id}`) })
const form = useForm()
const text = ref('')
async function send() {
  if (!(await form.submit(() => post(`/api/risk/concerns/${props.record.id}/answers`, { text: text.value })))) return
  text.value = ''
  toast('Sent')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Messages">
    <h2 class="font-semibold">Messages</h2>
    <p class="text-quiet">The person who reported reads this with their code. They do not see your name.</p>
    <ul v-if="data.messages.length" class="space-y-3">
      <li v-for="(m, i) in data.messages" :key="i" class="rounded-lg px-3 py-2" :class="m.mine ? 'bg-raised' : 'border border-line'">
        <p class="text-xs text-quiet">{{ m.person ?? 'The person who reported' }}, {{ formatMoment(m.at) }}</p>
        <p class="whitespace-pre-line break-words">{{ m.text }}</p>
      </li>
    </ul>
    <form v-if="data.mayAnswer" class="space-y-2" @submit.prevent="send">
      <textarea v-model="text" class="input min-h-20" rows="3" maxlength="10000" aria-label="Your message" placeholder="Thank them, ask a question, or say what happens next" />
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.text ?? form.problem.value }}</p>
      <UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value">Send</UButton>
    </form>
  </section>
</template>
