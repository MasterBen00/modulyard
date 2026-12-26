<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { typesQuery } from '../../../core/records/types'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { actionIcons, actions, whens, type SavedRule } from './automations'

const { data, error } = useQuery({ queryKey: ['automations'], queryFn: () => get<SavedRule[]>('/api/automations') })
const types = useQuery(typesQuery)
const title = (key: string) => types.data.value?.find((t) => t.key === key)?.title ?? 'Record'
</script>

<template>
  <PageHeader title="Automation" note="Rules that do small jobs by themselves."><UButton icon="i-lucide-plus" to="/settings/automations/new">Add rule</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-workflow" title="No rules yet" description="For example: when an order is above 50,000, give the manager a task." class="max-w-3xl" />
  <ul v-else class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="r in data" :key="r.id">
      <RouterLink :to="`/settings/automations/${r.id}`" class="flex items-center gap-4 px-4 py-3 hover:bg-raised/60">
        <span class="grid size-9 shrink-0 place-items-center rounded-lg bg-brand/10 text-brand"><UIcon :name="actionIcons[r.action]" class="size-4.5" /></span>
        <span class="min-w-0 flex-1"><span class="font-medium">{{ r.name }}</span><span class="block text-quiet">{{ title(r.type) }} {{ whens[r.startsWhen] }}: {{ actions[r.action].toLowerCase() }}. {{ r.lastRunAt ? `Last ran ${formatMoment(r.lastRunAt)}` : 'Has not run yet' }}.</span></span>
        <UBadge v-if="r.failed" color="error" variant="subtle">{{ r.failed }} failed</UBadge>
        <UBadge v-if="!r.active" color="neutral" variant="subtle">Off</UBadge>
      </RouterLink>
    </li>
  </ul>
</template>
