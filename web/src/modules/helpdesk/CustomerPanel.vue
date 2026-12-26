<script lang="ts">
export interface Cover { contract: string; plan: string; included: number | null; used: number; endsOn: string | null }
</script>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { iconOf } from '../../core/menu'
import type { One, Rec } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ id: string; contact: string | null; email: string | null; name: string | null; plan: Cover | null }>()
interface Linked { type: string; title: string; field: string; total: number; latest: { id: string; label: string }[] }
const contacts = '/api/records/contacts.contact/'
const person = useQuery({ queryKey: computed(() => ['record', 'contacts.contact', props.contact]), queryFn: () => get<One>(contacts + props.contact), enabled: computed(() => !!props.contact && can('contacts.contact.view')), retry: false })
const organisation = computed(() => person.data.value?.record.values.organisationId as string | null | undefined)
const linked = (id: () => string | null | undefined) => useQuery({ queryKey: computed(() => ['customer', id()]), queryFn: () => get<Linked[]>(`${contacts}${id()}/linked`), enabled: computed(() => !!id() && can('contacts.contact.view')), retry: false })
const own = linked(() => props.contact)
const theirs = linked(() => organisation.value)
// Without a contact, the email address still shows what they asked before.
const past = useQuery({
  queryKey: computed(() => ['list', 'helpdesk.ticket', 'from', props.email]), enabled: computed(() => !props.contact && !!props.email),
  queryFn: () => post<{ rows: Rec[] }>('/api/records/helpdesk.ticket/find', { filters: [{ field: 'requesterEmail', operator: 'is', value: props.email }], sort: '-createdAt' }),
})
const without = (groups: Linked[] | undefined) => (groups ?? []).map((g) => ({ ...g, latest: g.latest.filter((r) => r.id !== props.id), total: g.total - (g.latest.some((r) => r.id === props.id) ? 1 : 0) })).filter((g) => g.total > 0)
const groups = computed(() => [
  { title: '', items: without(own.data.value) },
  { title: person.data.value?.record.labels.organisationId ?? '', items: without(theirs.data.value) },
].filter((g) => g.items.length))
const earlier = computed(() => (past.data.value?.rows ?? []).filter((r) => r.id !== props.id))
const details = computed(() => { const v = person.data.value?.record.values; return [v?.email, v?.phone].filter(Boolean) as string[] })
</script>

<template>
  <section class="panel space-y-4 p-5 text-sm" aria-label="Customer">
    <div>
      <h2 class="mb-1 font-semibold">Customer</h2>
      <template v-if="contact && person.data.value">
        <RouterLink :to="`/r/contacts.contact/${contact}`" class="link break-words">{{ person.data.value.record.values.name }}</RouterLink>
        <p v-if="organisation">at <RouterLink :to="`/r/contacts.contact/${organisation}`" class="link">{{ person.data.value.record.labels.organisationId }}</RouterLink></p>
        <p v-for="d in details" :key="d" class="break-all text-quiet">{{ d }}</p>
      </template>
      <template v-else><p class="break-words">{{ name ?? email ?? 'Not set' }}</p><p v-if="email" class="text-quiet">{{ contact ? 'You cannot open this contact.' : 'Not in your contacts yet.' }}</p></template>
    </div>
    <div v-if="plan" class="rounded-lg bg-raised p-3">
      <p class="flex items-center gap-2 font-medium"><UIcon name="i-lucide-shield-check" class="size-4 shrink-0 text-quiet" />{{ plan.plan }}</p>
      <p :class="plan.included !== null && plan.used > plan.included ? 'text-bad' : 'text-quiet'">{{ plan.included === null ? `${plan.used} tickets that month, no limit` : `Ticket ${plan.used} of ${plan.included} that month` }}{{ plan.endsOn ? `, until ${formatDate(plan.endsOn)}` : '' }}</p>
    </div>
    <div v-for="g in groups" :key="g.title" class="space-y-3">
      <h3 v-if="g.title" class="border-t border-line pt-3 font-medium">{{ g.title }}</h3>
      <details v-for="l in g.items" :key="`${l.type} ${l.field}`" :open="l.type === 'helpdesk.ticket'">
        <summary class="flex items-center gap-2"><UIcon :name="iconOf(l.type)" class="size-4 shrink-0 text-quiet" /><span class="min-w-0 flex-1">{{ l.title }}<span v-if="g.items.filter((o) => o.type === l.type).length > 1" class="text-quiet">, {{ l.field.toLowerCase() }}</span></span><span class="text-quiet tabular-nums">{{ l.total }}</span></summary>
        <ul class="mt-1 space-y-1 pl-6"><li v-for="r in l.latest" :key="r.id"><RouterLink :to="`/r/${l.type}/${r.id}`" class="link break-words">{{ r.label }}</RouterLink></li></ul>
      </details>
    </div>
    <div v-if="earlier.length"><h3 class="mb-1 font-medium">Other tickets from this address</h3><ul class="space-y-1"><li v-for="r in earlier" :key="r.id"><RouterLink :to="`/r/helpdesk.ticket/${r.id}`" class="link break-words">{{ r.values.number }}: {{ r.values.subject }}</RouterLink></li></ul></div>
  </section>
</template>
