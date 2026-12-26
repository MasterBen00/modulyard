<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { download, get } from '../../../core/api'
import { can } from '../../../core/session'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'
import CompanyForm from './CompanyForm.vue'

const client = useQueryClient()
interface Plan { name: string | null; about: string | null; people: number | null; storageMb: number | null; modulesOff: string[]; usedPeople: number; usedBytes: number }
const plan = useQuery({ queryKey: ['company-plan'], queryFn: () => get<Plan>('/api/company/plan') })
const busy = ref(false)
async function save() {
  busy.value = true
  await attempt(() => download('GET', '/api/company/data', undefined, 'company data.zip'))
  busy.value = false
}
</script>

<template>
  <PageHeader title="Company" note="How your company looks and works. Only people with this permission see the page." />
  <CompanyForm @saved="client.invalidateQueries({ queryKey: ['types'] })" />
  <section v-if="plan.data.value?.name" class="panel mt-6 p-5" aria-label="Your plan">
    <h2 class="font-semibold">Your plan: {{ plan.data.value.name }}</h2>
    <p v-if="plan.data.value.about" class="mt-1 text-sm text-quiet">{{ plan.data.value.about }}</p>
    <dl class="mt-3 grid gap-4 text-sm sm:grid-cols-2">
      <div><dt>People: {{ plan.data.value.usedPeople }}{{ plan.data.value.people ? ` of ${plan.data.value.people}` : '' }}, invitations included</dt><dd v-if="plan.data.value.people"><UProgress class="mt-2" :model-value="Math.min(plan.data.value.usedPeople, plan.data.value.people)" :max="plan.data.value.people" aria-label="People used" /></dd></div>
      <div><dt>Attached files: {{ Math.ceil(plan.data.value.usedBytes / 1048576) }}{{ plan.data.value.storageMb ? ` of ${plan.data.value.storageMb}` : '' }} MB</dt><dd v-if="plan.data.value.storageMb"><UProgress class="mt-2" :model-value="Math.min(plan.data.value.usedBytes / 1048576, plan.data.value.storageMb)" :max="plan.data.value.storageMb" aria-label="Room used" /></dd></div>
    </dl>
    <p v-if="plan.data.value.modulesOff.length" class="mt-3 text-sm text-quiet">Not in your plan: {{ plan.data.value.modulesOff.join(', ') }}.</p>
  </section>
  <section v-if="can('owner')" class="panel mt-6 p-5" aria-label="Your data">
    <h2 class="font-semibold">Your data</h2>
    <p class="mt-1 text-sm text-quiet">Everything in this company as spreadsheets, in one zip file. Attached files, passwords and locked payslip amounts are not in it. Keep it safe: it holds personal details.</p>
    <UButton class="mt-3" color="neutral" variant="outline" icon="i-lucide-download" :loading="busy" @click="save">Download all data</UButton>
  </section>
</template>
