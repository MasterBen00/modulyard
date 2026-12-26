<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Connection { id: string; name: string; how: string; relation: string | null }
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'connections', props.record.version]), queryFn: () => get<Connection[]>(`/api/contacts/${props.record.id}/connections`) })
const adding = ref(false)
const kind = ref('')
const other = ref<string | null>(null)
const otherName = ref('')
const form = useForm()
function open() { kind.value = ''; other.value = null; otherName.value = ''; adding.value = true }
async function save() {
  if (!(await form.submit(() => post('/api/records/contacts.relation', { contactId: other.value, kind: kind.value, otherId: props.record.id })))) return
  adding.value = false
  await client.invalidateQueries({ queryKey: ['side', props.type.key] })
}
</script>

<template>
  <section v-if="data?.length || (can('contacts.relation.create') && !record.archived)" class="panel p-4 text-sm" aria-label="Connections">
    <div class="flex items-center justify-between gap-3"><h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-network" class="size-4 text-quiet" />Connections</h2><UButton v-if="can('contacts.relation.create') && !record.archived" color="neutral" variant="outline" @click="open">Add</UButton></div>
    <ul v-if="data?.length" class="mt-2 max-h-80 divide-y divide-line overflow-y-auto">
      <li v-for="c in data" :key="c.id + c.how" class="flex items-center justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/contacts.contact/${c.id}`" class="link block truncate">{{ c.name }}</RouterLink><span class="block truncate text-quiet">{{ c.how }}</span></span><RouterLink v-if="c.relation" :to="`/r/contacts.relation/${c.relation}`" class="link shrink-0" :aria-label="`Change the connection with ${c.name}`">Change</RouterLink></li>
    </ul>
    <p v-else class="mt-2 text-quiet">Its company group, the people who work there, owners, agents and guarantors.</p>
    <ModalDialog v-if="adding" :title="`Who is connected with ${record.values.name}?`" @close="adding = false">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <FormField v-slot="x" label="Contact" required :error="form.fields.value.contactId"><LinkInput :id="x.id" v-model="other" link-to="contacts.contact" :label="otherName" @picked="otherName = $event?.label ?? ''" /></FormField>
        <TextField v-model="kind" label="Is what" required help="Such as owner, agent, guarantor or accountant." :error="form.fields.value.kind" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Add</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
