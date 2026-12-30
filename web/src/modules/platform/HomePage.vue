<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useChooseCompany } from '../../core/choose'
import { get, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { iconOf } from '../../core/menu'
import { webModules } from '../../core/modules'
import { typesQuery } from '../../core/records/types'
import app from '../../app.json'
import { can, me } from '../../core/session'
import FirstStepsCard from './FirstStepsCard.vue'
import MorningSummary from './MorningSummary.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Approval { id: string; title: string; recordType: string; recordId: string }
const approvals = useQuery({ queryKey: ['my-approvals'], queryFn: () => get<Approval[]>('/api/my-approvals'), enabled: !!me.value?.companyId })
const types = useQuery({ ...typesQuery, enabled: !!me.value?.companyId })
// The everyday ones first, not the first ones of the alphabet.
const usual = webModules.flatMap((m) => m.firstSteps ?? []).map((s) => s.type)
const place = (key: string) => (usual.includes(key) ? usual.indexOf(key) : usual.length)
const adds = computed(() => (types.data.value ?? []).filter((t) => t.canCreate).sort((a, b) => place(a.key) - place(b.key)).slice(0, 8))
const shortcuts = computed(() => ((app as { shortcuts?: { to: string; title: string; icon: string; permission?: string }[] }).shortcuts ?? []).filter((s) => !s.permission || can(s.permission)))
const day = new Intl.DateTimeFormat('en-GB', { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date())
interface Task { id: string; title: string; dueOn: string | null; recordType: string; recordId: string }
const client = useQueryClient()
const tasks = useQuery({ queryKey: ['my-tasks'], queryFn: () => get<Task[]>('/api/my-tasks'), enabled: !!me.value?.companyId })
const choose = useChooseCompany()
const finish = (id: string) => attempt(async () => {
  await put(`/api/tasks/${id}`, { done: true })
  await client.invalidateQueries({ queryKey: ['my-tasks'] })
}, 'Task finished')
</script>

<template>
  <template v-if="!me?.companyId && me?.companies.length">
    <h1 class="text-2xl font-semibold">Go on to your company</h1>
    <p class="mt-2 text-quiet">It opens only through its own sign-in.</p>
    <ul class="mt-5 max-w-md space-y-2"><li v-for="c in me.companies" :key="c.id"><UButton size="lg" color="neutral" variant="outline" icon="i-lucide-building" trailing-icon="i-lucide-arrow-right" class="w-full" @click="choose(c.id)">{{ c.name }}</UButton></li></ul>
  </template>
  <template v-else-if="!me?.companyId">
    <h1 class="text-2xl font-semibold">You are not in a company</h1>
    <p class="mt-2 text-quiet">Ask an owner to invite you, or <RouterLink to="/new-company" class="link">start your own company</RouterLink>.</p>
  </template>
  <template v-else>
    <p v-if="me.owner && !me.company?.setupDone" class="panel mb-6 flex max-w-3xl flex-wrap items-center justify-between gap-3 px-4 py-3 text-sm">Your company is not set up yet.<UButton to="/setup">Set up</UButton></p>
    <section v-if="approvals.data.value?.length" class="mb-8" aria-label="Waiting for your approval">
      <h2 class="mb-3 text-lg font-semibold">Waiting for your approval</h2>
      <ul class="panel divide-y divide-line text-sm"><li v-for="a in approvals.data.value" :key="a.id"><RouterLink :to="`/r/${a.recordType}/${a.recordId}`" class="flex items-center gap-3 px-4 py-3 hover:bg-raised"><UIcon name="i-lucide-stamp" class="size-4 shrink-0 text-brand" /><span class="min-w-0 flex-1 break-words">{{ a.title }}</span><UIcon name="i-lucide-chevron-right" class="size-4 text-quiet" /></RouterLink></li></ul>
    </section>
    <FirstStepsCard />
    <MorningSummary />
    <PageHeader title="Your tasks" :note="day" />
    <div class="grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_18rem]">
    <ul v-if="tasks.data.value?.length" class="panel divide-y divide-line text-sm">
      <li v-for="t in tasks.data.value" :key="t.id" class="flex items-center gap-3 px-4 py-3">
        <input type="checkbox" class="size-4 accent-brand" :aria-label="`Finish ${t.title}`" @change="finish(t.id)" />
        <RouterLink :to="`/r/${t.recordType}/${t.recordId}`" class="min-w-0 flex-1 truncate hover:underline">{{ t.title }}</RouterLink>
        <span v-if="t.dueOn" :class="t.dueOn < today() ? 'text-bad' : 'text-quiet'">{{ t.dueOn === today() ? 'Today' : formatDate(t.dueOn) }}</span>
      </li>
    </ul>
    <UEmpty v-else-if="tasks.data.value" icon="i-lucide-list-checks" title="Nothing to do" description="Tasks given to you on any record appear here." />
    <div v-else class="panel space-y-4 p-4"><USkeleton v-for="i in 3" :key="i" class="h-5" /></div>
    <div class="space-y-6">
    <section v-if="shortcuts.length" class="panel p-2" aria-label="Go to">
      <h2 class="px-3 pt-2 pb-1 text-sm font-semibold">Go to</h2>
      <RouterLink v-for="s in shortcuts" :key="s.to" :to="s.to" class="flex items-center gap-3 rounded-lg px-3 py-2 text-sm hover:bg-raised"><span class="grid size-8 place-items-center rounded-lg bg-brand/10 text-brand"><UIcon :name="s.icon" class="size-4" /></span>{{ s.title }}<UIcon name="i-lucide-chevron-right" class="ml-auto size-4 text-quiet" /></RouterLink>
    </section>
    <section v-if="adds.length" class="panel p-2">
      <h2 class="px-3 pt-2 pb-1 text-sm font-semibold">Add something</h2>
      <RouterLink v-for="t in adds" :key="t.key" :to="`/r/${t.key}/new`" class="group flex items-center gap-3 rounded-lg px-3 py-2 text-sm hover:bg-raised"><span class="grid size-8 place-items-center rounded-lg bg-brand/10 text-brand"><UIcon :name="iconOf(t.key)" class="size-4" /></span>{{ t.title }}<UIcon name="i-lucide-plus" class="ml-auto size-4 text-quiet" /></RouterLink>
    </section>
    </div>
    </div>
  </template>
</template>
