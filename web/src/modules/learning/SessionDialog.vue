<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ course: string }>()
const emit = defineEmits<{ close: []; planned: [] }>()
const { data: topics } = useQuery({ queryKey: ['learning-topics', props.course], queryFn: () => get<{ lesson: string; title: string }[]>(`/api/m/learning/courses/${props.course}/topics`) })
const s = ref({ lesson: null as string | null, kind: 'CLASSROOM', date: '', starts: '10:00', minutes: 60 as number | '', places: 10 as number | '', place: '', link: '' })
watch(topics, (t) => { s.value.lesson ??= t?.[0]?.lesson ?? null }, { immediate: true })
const form = useForm()
async function plan() {
  const v = s.value
  if (!(await form.submit(() => post(`/api/m/learning/courses/${props.course}/sessions`, { ...v, date: v.date || null, minutes: v.minutes || null, places: v.places || null, place: v.kind === 'CLASSROOM' ? v.place : null, link: v.kind === 'ONLINE' ? v.link : null })))) return
  toast('Planned')
  emit('planned')
}
</script>

<template>
  <ModalDialog title="Plan a session" @close="emit('close')">
    <p v-if="topics && !topics.length" class="text-sm">No published version of this course has a session lesson. Add one and publish first.</p>
    <form v-else class="space-y-4" novalidate @submit.prevent="plan">
      <FormField v-slot="x" label="Lesson" :error="form.fields.value.lesson"><select :id="x.id" v-model="s.lesson" class="input"><option v-for="t in topics" :key="t.lesson" :value="t.lesson">{{ t.title }}</option></select></FormField>
      <FormField v-slot="x" label="Kind"><select :id="x.id" v-model="s.kind" class="input"><option value="CLASSROOM">Classroom</option><option value="ONLINE">Online</option></select></FormField>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="s.date" label="Date" type="date" required :error="form.fields.value.date" /><TextField v-model="s.starts" label="Time" type="time" required :error="form.fields.value.starts" /></div>
      <div class="grid grid-cols-2 gap-4">
        <FormField v-slot="x" label="Minutes" required :error="form.fields.value.minutes"><input :id="x.id" v-model.number="s.minutes" type="number" min="5" max="1440" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Places" required :error="form.fields.value.places"><input :id="x.id" v-model.number="s.places" type="number" min="1" max="10000" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      </div>
      <TextField v-if="s.kind === 'CLASSROOM'" v-model="s.place" label="Where" required maxlength="300" :error="form.fields.value.place" />
      <TextField v-else v-model="s.link" label="Address to join" type="url" required placeholder="https://" maxlength="500" help="Only people with a place see it." :error="form.fields.value.link" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Plan</UButton>
    </form>
  </ModalDialog>
</template>
