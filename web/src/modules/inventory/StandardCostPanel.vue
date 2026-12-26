<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'

/** What goods should cost: the lists, the reports, and a quick start from today's cost. */
const client = useQueryClient()
const form = useForm()
const asking = ref(false)
const made = ref<number | null>(null)
async function start() {
  if (!asking.value) { asking.value = true; return }
  asking.value = false
  await form.submit(async () => { made.value = (await post<{ made: number }>('/api/inventory/standard-costs/from-today')).made })
  await client.invalidateQueries({ queryKey: ['list'] })
}
</script>

<template>
  <section v-if="can('inventory.standard_cost.view')" class="panel mt-6 max-w-2xl space-y-3 p-5 text-sm sm:p-6" aria-label="Standard costs">
    <h2 class="text-base font-semibold">Standard costs</h2>
    <p class="text-quiet">Say what goods should cost, and see where buying or making them cost more. The books keep the real cost.</p>
    <p class="flex flex-wrap gap-x-4 gap-y-2"><RouterLink to="/r/inventory.standard_cost" class="link">All standard costs</RouterLink><template v-if="can('inventory.reports.view')"><RouterLink to="/reports/inventory.cost_differences" class="link">Differences</RouterLink><RouterLink to="/reports/inventory.standard_value" class="link">Stock at standard cost</RouterLink></template></p>
    <UButton v-if="can('inventory.standard_cost.create')" color="neutral" variant="outline" size="sm" :loading="form.busy.value" @click="start">{{ asking ? 'Yes, for all goods in stock' : "Use today's cost as the standard" }}</UButton>
    <p v-if="made !== null" role="status">{{ made ? `${made} standard costs start today.` : 'Nothing to change: every item in stock has its standard cost.' }}</p>
    <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
  </section>
</template>
