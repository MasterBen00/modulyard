<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatMoment, fromWallClock } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { api } from './chat'

/** @prop text what is in the box now */
const props = defineProps<{ channel: string; text: string }>()
const emit = defineEmits<{ close: []; planned: [] }>()
interface Waiting { id: string; text: string; at: string; problem: string | null }
const key = ['chat', 'later', props.channel]
const { data } = useQuery({ queryKey: key, queryFn: () => get<Waiting[]>(`${api}/channels/${props.channel}/later`) })
const cache = useQueryClient()
const form = useForm()
const text = ref(props.text)
const at = ref('')
async function save() {
  if (!(await form.submit(() => post(`${api}/channels/${props.channel}/later`, { text: text.value, at: fromWallClock(at.value) })))) return
  toast(`It goes out on ${formatMoment(fromWallClock(at.value))}`)
  await cache.invalidateQueries({ queryKey: key })
  emit('planned')
}
async function drop(id: string) {
  await attempt(() => remove(`${api}/later/${id}`), 'It will not be sent')
  await cache.invalidateQueries({ queryKey: key })
}
</script>

<template>
  <ModalDialog title="Send later" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Message" required :error="form.fields.value.text"><textarea :id="x.id" v-model="text" class="input min-h-24" rows="3" :aria-describedby="x.describedby" /></FormField>
      <TextField v-model="at" type="datetime-local" label="When" required help="In your company's time zone." :error="form.fields.value.at" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Plan it</UButton>
    </form>
    <section v-if="data?.length" class="mt-6 text-sm" aria-label="Waiting to be sent">
      <h3 class="mb-1 font-semibold">Waiting to be sent</h3>
      <ul class="divide-y divide-line">
        <li v-for="m in data" :key="m.id" class="flex items-start gap-3 py-2">
          <span class="min-w-0 flex-1"><span class="line-clamp-2 break-words">{{ m.text }}</span><span class="block text-xs" :class="m.problem ? 'text-bad' : 'text-quiet'">{{ m.problem ? `Not sent: ${m.problem}` : formatMoment(m.at) }}</span></span>
          <UButton size="xs" color="neutral" variant="outline" @click="drop(m.id)">Remove</UButton>
        </li>
      </ul>
    </section>
  </ModalDialog>
</template>
