<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

interface Offer { key: string; name: string; about: string; source: string | null }
const router = useRouter()
const { data } = useQuery({ queryKey: ['accounting', 'tax-forms'], queryFn: () => get<Offer[]>('/api/accounting/tax-forms'), enabled: can('accounting.tax_form.create') })
const busy = ref('')
async function add(key: string) {
  busy.value = key
  await attempt(async () => router.push(`/r/accounting.tax_form/${(await post<{ id: string }>(`/api/accounting/tax-forms/${key}`)).id}`))
  busy.value = ''
}
</script>

<template>
  <section v-if="data" class="panel mt-6 max-w-4xl p-5 sm:p-6" aria-label="Forms for tax returns">
    <h2 class="font-semibold">Forms for tax returns</h2>
    <p class="mt-1 text-sm text-quiet">Start from one of these and change the boxes to match your country's form. Check it with your tax office before you file. <RouterLink to="/r/accounting.tax_form" class="link">Your forms</RouterLink></p>
    <ul class="mt-4 divide-y divide-line"><li v-for="f in data" :key="f.key" class="flex flex-wrap items-center gap-3 py-3 text-sm"><span class="min-w-0 flex-1 basis-64"><span class="font-medium">{{ f.name }}</span><span class="block text-quiet">{{ f.about }}</span></span><UButton size="sm" color="neutral" variant="outline" :loading="busy === f.key" :aria-label="`Add ${f.name}`" @click="add(f.key)">Add</UButton></li></ul>
  </section>
</template>
