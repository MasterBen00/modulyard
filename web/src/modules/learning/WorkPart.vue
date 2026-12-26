<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { size } from './text'
import type { LessonData } from './types'
import { sendFile } from './upload'
import WorkList from './WorkList.vue'

const props = defineProps<{ task: NonNullable<LessonData['task']>; active: boolean; at: string; lesson: string }>()
const emit = defineEmits<{ changed: [] }>()
const last = computed(() => props.task.works[0])
const writing = computed(() => props.active && (!last.value || last.value.state === 'AGAIN'))
const text = ref('')
const files = ref<{ id: string; name: string; size: number }[]>([])
const percent = ref<number | null>(null)
const upload = useForm()
const form = useForm()
async function add(event: Event) {
  const input = event.target as HTMLInputElement
  const chosen = [...(input.files ?? [])]
  input.value = ''
  await upload.submit(async () => {
    for (const f of chosen) {
      percent.value = 0
      files.value.push({ id: await sendFile(`${props.at}/files`, `${props.at}/files`, f, (p) => (percent.value = p)), name: f.name, size: f.size })
    }
  })
  percent.value = null
}
async function send() {
  if (!(await form.submit(() => post(`${props.at}/lessons/${props.lesson}/assignment`, { text: text.value, files: files.value.map((f) => f.id) })))) return
  text.value = ''
  files.value = []
  toast('Handed in')
  emit('changed')
}
</script>

<template>
  <section class="space-y-5" aria-label="Assignment">
    <p class="text-sm">You need {{ formatNumber(task.pass) }} of {{ formatNumber(task.most) }} points.<template v-if="last?.state === 'WAITING'"> Handed in {{ formatMoment(last.handedInAt) }}. A trainer looks at it, and you get an email when it is marked.</template></p>
    <WorkList v-if="task.works.length" :works="task.works" :at="`${at}/files/`" />
    <form v-if="writing" class="space-y-4" novalidate @submit.prevent="send">
      <FormField v-slot="x" :label="last ? 'Your new answer' : 'Your answer'" :error="form.fields.value.text"><textarea :id="x.id" v-model="text" class="input min-h-40" maxlength="50000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div v-if="task.files" class="space-y-2 text-sm">
        <ul v-if="files.length" class="space-y-1"><li v-for="(f, i) in files" :key="f.id" class="flex items-center gap-2"><UIcon name="i-lucide-paperclip" class="size-4 shrink-0 text-quiet" /><span class="min-w-0 break-words">{{ f.name }}<span class="text-quiet">, {{ size(f.size) }}</span></span><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove ${f.name}`" @click="files.splice(i, 1)" /></li></ul>
        <FileButton v-if="files.length < 5" :label="percent === null ? 'Add files' : `Sending, ${percent}%`" multiple :busy="upload.busy.value" @change="add" />
        <p class="text-quiet">Up to 5 files of 50 MB: documents, pictures, PDF or ZIP.</p>
        <p v-if="upload.problem.value" role="alert" class="text-bad">{{ upload.problem.value }}</p>
      </div>
      <p v-if="form.problem.value && !form.fields.value.text" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="upload.busy.value">Hand in</UButton>
    </form>
  </section>
</template>
