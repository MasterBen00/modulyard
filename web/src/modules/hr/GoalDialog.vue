<script setup lang="ts">
import { ref } from 'vue'
import { post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { goalStates, type Colleague, type Goal } from './growth'
import { useRefresh } from './hr'

/** For one's own goals, or with a team for the goals of people below. */
const props = defineProps<{ goal?: Goal; team?: Colleague[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const values = ref({ employeeId: props.goal?.employeeId ?? props.team?.[0]?.id ?? null, name: props.goal?.name ?? '', about: props.goal?.about ?? '', dueOn: props.goal?.dueOn ?? '', progress: props.goal?.progress ?? 0, state: props.goal?.state ?? 'OPEN' })
async function save() {
  const body = { ...values.value, about: values.value.about || null, dueOn: values.value.dueOn || null, progress: Number(values.value.progress) }
  if (!(await form.submit(() => (props.goal ? put(`/api/hr/growth/goals/${props.goal.id}`, body) : post('/api/hr/growth/goals', body))))) return
  toast('Saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="goal ? 'Change the goal' : 'New goal'" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-if="team && !goal" v-slot="x" label="For" :error="form.fields.value.employeeId"><select :id="x.id" v-model="values.employeeId" class="input"><option v-for="p in team" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField>
      <TextField v-model="values.name" label="Goal" required :error="form.fields.value.name" />
      <FormField v-slot="x" label="How you know it is reached" :error="form.fields.value.about"><textarea :id="x.id" v-model="values.about" class="input min-h-20" rows="3" /></FormField>
      <TextField v-model="values.dueOn" label="Reach it by" type="date" :error="form.fields.value.dueOn" />
      <template v-if="goal">
        <FormField v-slot="x" :label="`Done: ${values.progress}%`" :error="form.fields.value.progress"><input :id="x.id" v-model="values.progress" type="range" min="0" max="100" step="5" class="w-full accent-primary" /></FormField>
        <FormField v-slot="x" label="State" :error="form.fields.value.state"><select :id="x.id" v-model="values.state" class="input"><option v-for="(title, key) in goalStates" :key="key" :value="key">{{ title }}</option></select></FormField>
      </template>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
