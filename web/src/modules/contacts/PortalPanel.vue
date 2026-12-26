<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

/** Who at this customer or supplier may sign in to the portal. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const may = computed(() => can('contacts.portal_person.view') && !props.record.archived && !!(props.record.values.customer || props.record.values.supplier))
const { data: address } = useQuery({ queryKey: ['portal-address'], queryFn: () => get<{ url: string }>('/api/contacts/portal'), enabled: may })
const { data: people } = useQuery({
  queryKey: computed(() => ['list', 'contacts.portal_person', props.record.id]), enabled: may,
  queryFn: () => post<{ rows: Rec[] }>('/api/records/contacts.portal_person/find', { filters: [{ field: 'contactId', operator: 'is', value: props.record.id }] }),
})
const sent = ref<string[]>([])
async function invite(id: string) {
  if (await attempt(() => post(`/api/records/contacts.portal_person/${id}/actions/invite`), 'Invitation sent')) sent.value.push(id)
  await client.invalidateQueries({ queryKey: ['list'] })
}
const add = computed(() => newWith('contacts.portal_person', { contactId: props.record.id, name: props.record.values.kind === 'PERSON' ? props.record.values.name : null, email: props.record.values.email }, { contactId: props.record.values.name as string }))
</script>

<template>
  <section v-if="may" class="panel p-4 text-sm" aria-label="Portal">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Portal</h2><UButton v-if="can('contacts.portal_person.create')" size="sm" color="neutral" variant="outline" :to="add">Give access</UButton></div>
    <ul v-if="people?.rows.length" class="mt-3 space-y-2"><li v-for="p in people.rows" :key="p.id" class="flex items-center justify-between gap-2"><RouterLink :to="`/r/contacts.portal_person/${p.id}`" class="link min-w-0 break-words">{{ p.values.name }}</RouterLink><span v-if="!p.values.active" class="text-quiet">Switched off</span><button v-else-if="can('contacts.portal_person.edit') && !sent.includes(p.id)" type="button" class="link shrink-0" @click="invite(p.id)">Send invitation</button></li></ul>
    <p v-else class="mt-2 text-quiet">Nobody has access yet. People with access see their quotes, orders and invoices, answer them and order again.</p>
    <p v-if="address && people?.rows.length" class="mt-3 text-quiet">They sign in at <a :href="address.url" target="_blank" rel="noopener" class="link">your portal page</a>.</p>
  </section>
</template>
