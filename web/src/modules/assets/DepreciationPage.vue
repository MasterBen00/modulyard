<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { monthOf, orNull, useRefresh } from './kit'

interface Preview { month: string; months: number; amount: string; problem: string | null; automatic: boolean }
const before = new Date(`${today().slice(0, 7)}-01T00:00:00Z`)
before.setUTCMonth(before.getUTCMonth() - 1)
const latest = before.toISOString().slice(0, 7)
const month = ref(latest)
const postOn = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'assets', 'depreciation', month.value]), queryFn: () => get<Preview>(`/api/assets/depreciation?month=${month.value}`), enabled: computed(() => !!month.value) })
const refresh = useRefresh()
const form = useForm()
async function save() {
  let posted = 0
  const ok = await form.submit(async () => { posted = (await post<{ posted: number }>('/api/assets/depreciation', { month: month.value, postOn: orNull(postOn.value) })).posted })
  if (ok) toast(`${posted} posted`)
  await refresh()
}
</script>

<template>
  <PageHeader title="Post depreciation" note="What your assets lost in value, month by month." />
  <form class="panel max-w-2xl space-y-4 p-5 sm:p-6" novalidate @submit.prevent="save">
    <TextField v-model="month" label="Up to and with this month" type="month" :max="latest" :error="form.fields.value.month" />
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <div v-if="data.months" class="rounded-lg border border-line p-4 text-sm"><p class="text-2xl font-semibold tabular-nums">{{ formatMoney(data.amount) }}</p><p class="text-quiet">{{ data.months === 1 ? 'One entry waits' : `${data.months} entries wait` }}, one for each asset and month, up to {{ monthOf(data.month) }}.</p></div>
      <p v-else class="text-sm text-quiet">Everything up to {{ monthOf(data.month) }} is posted.</p>
      <template v-if="data.problem">
        <p role="alert" class="text-sm text-bad">{{ data.problem }}</p>
        <TextField v-model="postOn" label="Post the closed months on" type="date" :max="today()" :error="form.fields.value.postOn" help="A day that is still open in the books. Months that are open keep their own last day." />
      </template>
      <p class="text-sm text-quiet">{{ data.automatic ? 'This happens by itself after each month. Here you can do it sooner or see what stopped it.' : 'It does not happen by itself. You can change that in the asset settings.' }}</p>
    </template>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value" :disabled="!data?.months">Post</UButton><UButton color="neutral" variant="outline" to="/reports/assets.depreciation_plan">See the plan</UButton><UButton color="neutral" variant="outline" to="/reports/assets.books">Compare with the books</UButton></div>
  </form>
</template>
