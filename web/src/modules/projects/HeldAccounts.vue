<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Where money that is held back is booked until it is due. */
interface Accounts { clientHeldAccountId: string | null; clientHeldAccount: string | null; heldAccountId: string | null; heldAccount: string | null }
const client = useQueryClient()
const form = useForm()
const { data } = useQuery({ queryKey: ['projects-held-accounts'], queryFn: () => get<Accounts>('/api/projects/held-accounts') })
const values = ref<Accounts>({ clientHeldAccountId: null, clientHeldAccount: null, heldAccountId: null, heldAccount: null })
watch(data, (d) => { if (d) values.value = { ...d } }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/projects/held-accounts', values.value))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['projects-held-accounts'] })
}
</script>

<template>
  <form v-if="data" class="panel mt-4 max-w-2xl space-y-4 p-5 sm:p-6" novalidate @submit.prevent="save">
    <div><h2 class="font-semibold">Money held back in building work</h2><p class="mt-1 text-sm text-quiet">Part of an invoice is often paid only after the work has proved to be good. Until then it waits in these accounts.</p></div>
    <FormField v-slot="x" label="Held back by clients" :error="form.fields.value.clientHeldAccountId"><LinkInput :id="x.id" v-model="values.clientHeldAccountId" link-to="accounting.account" :label="values.clientHeldAccount ?? undefined" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
    <FormField v-slot="x" label="Held back from subcontractors" :error="form.fields.value.heldAccountId"><LinkInput :id="x.id" v-model="values.heldAccountId" link-to="accounting.account" :label="values.heldAccount ?? undefined" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save accounts</UButton>
  </form>
</template>
