<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { API, tags } from './kit'

const router = useRouter()
const program = ref<string | null>(null)
const input = ref('')
const requestId = crypto.randomUUID()
const form = useForm()
async function start() {
  let id = ''
  if (await form.submit(async () => { id = (await post<{ id: string }>(API + '/loads', { requestId, programId: program.value, tags: tags(input.value) })).id }))
    await router.push(`/r/laundry.load/${id}`)
}
</script>

<template>
  <PageHeader title="Start a machine load" :back="{ to: '/laundry/scan', title: 'Scan laundry' }" />
  <form class="panel max-w-xl space-y-4 p-4" novalidate @submit.prevent="start">
    <FormField v-slot="f" label="Machine program" required :error="form.fields.value.programId">
      <LinkInput :id="f.id" v-model="program" link-to="laundry.program" :describedby="f.describedby" :invalid="f.invalid" />
    </FormField>
    <FormField v-slot="f" label="Tags in the load" help="Scan or enter one tag per line." required :error="form.fields.value.tags">
      <textarea :id="f.id" v-model="input" class="input min-h-28 w-full" :aria-invalid="f.invalid" :aria-describedby="f.describedby" />
    </FormField>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" class="text-bad" role="alert">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Start load</UButton>
  </form>
</template>
