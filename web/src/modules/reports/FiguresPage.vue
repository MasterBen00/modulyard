<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { today } from '../../core/format'
import { webModules } from '../../core/modules'
import { can } from '../../core/session'
import FindBox from '../../core/ui/FindBox.vue'
import { matches } from '../../core/ui/find'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import AlertsPanel from './AlertsPanel.vue'
import GoalsPanel from './GoalsPanel.vue'
import { figuresQuery } from './reports'

const client = useQueryClient()
const { data, error } = useQuery(figuresQuery)
const wanted = ref('')
const groups = computed(() => webModules.map((m) => ({ title: m.title, icon: m.icon, figures: (data.value ?? []).filter((f) => f.module === m.key && matches(wanted.value, f.title, f.about, m.title)) })).filter((g) => g.figures.length))
const start = today().slice(0, 7)
const months = Array.from({ length: 6 }, (_, i) => { const d = new Date(Date.UTC(Number(start.slice(0, 4)), Number(start.slice(5)) - 1 + i, 1)); return { day: d.toISOString().slice(0, 10), title: new Intl.DateTimeFormat('en-GB', { month: 'short', year: 'numeric', timeZone: 'UTC' }).format(d) } })
interface Target { figure: string; month: string; amount: string | null }
const targets = useQuery({ queryKey: ['targets', start], queryFn: () => get<Target[]>(`/api/figures/targets?from=${months[0]!.day}&to=${months.at(-1)!.day}`) })
const typed = reactive<Record<string, string>>({})
watch(() => targets.data.value, (all) => all?.forEach((t) => (typed[`${t.figure} ${t.month}`] = String(t.amount))), { immediate: true })
const save = (figure: string, month: string) => {
  const text = (typed[`${figure} ${month}`] ?? '').replaceAll(',', '').trim()
  if (text === String(targets.data.value?.find((t) => t.figure === figure && t.month === month)?.amount ?? '')) return
  void attempt(async () => {
    if (text && !Number.isFinite(Number(text))) throw new Error('Enter a number.')
    await put('/api/figures/targets', { figure, month, amount: text || null })
    await client.invalidateQueries({ queryKey: ['targets'] })
    await client.invalidateQueries({ queryKey: ['list'] })
  }, text ? 'Target saved' : 'Target removed')
}
</script>

<template>
  <PageHeader title="Figures and goals" note="Each figure has one meaning, wherever it is shown. A target is for a whole month." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-target" title="No figures for you" description="Your role does not include any business figures." class="max-w-3xl" />
  <GoalsPanel v-if="data" :figures="data" />
  <AlertsPanel v-if="data?.length" :figures="data" />
  <FindBox v-if="data?.length" v-model="wanted" label="Search figures" />
  <section v-for="g in groups" :key="g.title" class="mb-8" :aria-label="g.title">
    <h2 class="mb-3 flex items-center gap-2 font-semibold"><UIcon :name="g.icon" class="size-4 text-quiet" />{{ g.title }}</h2>
    <div class="panel overflow-x-auto"><table class="table stack">
      <thead class="max-sm:hidden!"><tr><th scope="col" class="min-w-72">Figure</th><th v-for="m in months" :key="m.day" scope="col" class="text-right">{{ m.title }}</th></tr></thead>
      <tbody><tr v-for="f in g.figures" :id="f.key" :key="f.key" class="scroll-mt-20 align-top target:bg-brand/6">
        <td><span class="font-medium">{{ f.title }}</span><span class="mt-0.5 block max-w-prose text-quiet">{{ f.about }}</span></td>
        <td v-for="m in months" :key="m.day" class="sm:px-1!" :data-label="m.title"><input v-if="can('reports.targets.edit')" v-model="typed[`${f.key} ${m.day}`]" class="input w-28 text-right tabular-nums max-sm:w-20" inputmode="decimal" :aria-label="`Target for ${f.title}, ${m.title}`" @change="save(f.key, m.day)" /><span v-else class="block text-right tabular-nums">{{ typed[`${f.key} ${m.day}`] ?? '' }}</span></td>
      </tr></tbody>
    </table></div>
  </section>
</template>
