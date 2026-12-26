<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ record: Rec }>()
interface State { packs: { id: string; name: string; hours: string; used: string; startsOn: string; usableUntil: string; invoiceId: string | null }[]; left: string; extra: string; extraPrice: string | null }
const client = useQueryClient()
const router = useRouter()
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'project-prepaid', props.record.id]), queryFn: () => get<State>(`/api/projects/${props.record.id}/prepaid`) })
const add = computed(() => newWith('projects.hour_pack', { projectId: props.record.id }, { projectId: props.record.values.name as string }))
const recent = computed(() => [...(data.value?.packs ?? [])].reverse().slice(0, 6))
const asking = ref(false)
async function bill() {
  asking.value = false
  await attempt(async () => {
    const { id } = await post<{ id: string }>(`/api/projects/${props.record.id}/prepaid/extra`, {})
    await client.invalidateQueries({ queryKey: ['list'] })
    await router.push(`/r/projects.hour_pack/${id}`)
  }, 'Invoice started for the extra hours')
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Prepaid hours">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Prepaid hours</h2><UButton v-if="!record.archived && can('projects.hour_pack.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :to="add">Add hours</UButton></div>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p class="mt-2 text-2xl font-semibold tabular-nums">{{ formatNumber(data.left) }}<span class="ml-2 text-sm font-normal text-quiet">hours left today</span></p>
      <div v-if="Number(data.extra)" class="mt-3">
        <p class="text-bad">{{ formatNumber(data.extra) }} hours were worked that nobody paid ahead{{ data.extraPrice === null ? '. Some have no price per hour.' : `, worth ${formatMoney(data.extraPrice)}.` }}</p>
        <UButton v-if="data.extraPrice !== null && can('projects.project.bill')" class="mt-2" size="sm" @click="asking = true">Bill the extra hours</UButton>
      </div>
      <ul v-if="recent.length" class="mt-3 space-y-2.5">
        <li v-for="p in recent" :key="p.id">
          <div class="flex justify-between gap-3"><RouterLink :to="`/r/projects.hour_pack/${p.id}`" class="link min-w-0 truncate">{{ p.name }}</RouterLink><span class="shrink-0 tabular-nums">{{ formatNumber(p.used) }} of {{ formatNumber(p.hours) }}</span></div>
          <p class="text-quiet">Until {{ formatDate(p.usableUntil) }}{{ p.invoiceId ? '' : ', no invoice yet' }}</p>
        </li>
      </ul>
      <p v-else class="mt-2 text-quiet">Nothing was bought ahead yet.</p>
    </template>
    <ModalDialog v-if="asking && data" title="Bill the extra hours?" @close="asking = false">
      <p class="text-sm">{{ formatNumber(data.extra) }} hours are added as a pack of their own, with a draft invoice.</p>
      <UButton class="mt-4" @click="bill">Start the invoice</UButton>
    </ModalDialog>
  </section>
</template>
