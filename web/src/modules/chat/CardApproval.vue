<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Answers a request without leaving the chat. The buttons are only for the person who was asked. */
const props = defineProps<{ approval: string; name: string }>()
const client = useQueryClient()
const form = useForm()
const refusing = ref(false)
const note = ref('')
async function decide(approve: boolean) {
  if (!(await form.submit(() => post(`/api/approvals/${props.approval}`, { approve, note: note.value })))) return
  toast(approve ? 'Approved' : 'Sent back')
  refusing.value = false
  await Promise.all([['chat', 'cards'], ['my-approvals'], ['side'], ['record'], ['list']].map((queryKey) => client.invalidateQueries({ queryKey })))
}
</script>

<template>
  <form class="mt-1.5 max-w-sm text-sm" :aria-label="`Approval of ${name}`" @submit.prevent="decide(false)">
    <template v-if="refusing"><textarea v-model="note" class="input min-h-16" aria-label="Why" placeholder="Say why" /></template>
    <p v-if="form.problem.value" role="alert" class="mt-1 text-bad">{{ form.fields.value.note ?? form.problem.value }}</p>
    <div class="mt-1.5 flex gap-2">
      <template v-if="refusing"><UButton type="submit" size="sm" :disabled="form.busy.value">Send back</UButton><UButton size="sm" color="neutral" variant="ghost" @click="refusing = false">Cancel</UButton></template>
      <template v-else><UButton size="sm" icon="i-lucide-check" :disabled="form.busy.value" @click="decide(true)">Approve</UButton><UButton size="sm" color="neutral" variant="outline" :disabled="form.busy.value" @click="refusing = true">Send back</UButton></template>
    </div>
  </form>
</template>
