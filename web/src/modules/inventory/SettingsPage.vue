<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import StandardCostPanel from './StandardCostPanel.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { costMethod: string; allowNegative: boolean; started: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['stock-settings'], queryFn: () => get<Settings>('/api/inventory/settings') })
const form = useForm()
const method = ref('AVERAGE')
const below = ref(false)
watch(data, (s) => { if (s) [method.value, below.value] = [s.costMethod, s.allowNegative] }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/inventory/settings', { costMethod: method.value, allowNegative: below.value }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['stock-settings'] })
}
const methods = [
  { key: 'AVERAGE', title: 'Average cost', about: 'Every piece of an item costs the same: all that was paid, shared over what is there. The usual choice.' },
  { key: 'FIFO', title: 'First in, first out', about: 'What came in first leaves first, at the price it was bought for.' },
]
</script>

<template>
  <PageHeader title="Stock settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-4 p-5 sm:p-6" novalidate @submit.prevent="save">
    <h2 class="font-semibold">What goods cost</h2>
    <p v-if="data.started" class="text-sm text-quiet">Goods have moved already, so this stays as it is.</p>
    <label v-for="m in methods" :key="m.key" class="flex items-start gap-3 rounded-lg border border-line p-4 has-checked:border-brand" :class="data.started ? 'opacity-70' : 'cursor-pointer'">
      <input v-model="method" type="radio" name="method" :value="m.key" :disabled="data.started" class="mt-0.5 size-4 accent-brand" />
      <span class="text-sm"><span class="font-medium">{{ m.title }}</span><span class="block text-quiet">{{ m.about }}</span></span>
    </label>
    <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="below" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span><span class="font-medium">Let deliveries go below zero</span><span class="block text-quiet">For goods that leave before their receipt is entered. They show up in the shortages report until you enter it.</span></span></label>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.fields.value.costMethod ?? form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <StandardCostPanel />
</template>
