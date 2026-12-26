<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['property', 'settings'], queryFn: () => get<{ dueDays: number; daysAhead: number; automatic: boolean; emailBills: boolean }>('/api/property/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ dueDays: '7', daysAhead: '7', automatic: false, emailBills: true })
watch(data, (d) => { if (d) v.value = { ...d, dueDays: String(d.dueDays), daysAhead: String(d.daysAhead) } }, { immediate: true })
const whole = (text: string) => (/^\d{1,4}$/.test(text.trim()) ? Number(text) : -1)
async function save() {
  if (!(await form.submit(() => put('/api/property/settings', { ...v.value, dueDays: whole(v.value.dueDays), daysAhead: whole(v.value.daysAhead) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['property'] })
}
</script>

<template>
  <PageHeader title="Property settings" note="How rent and other charges become invoices." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="v.daysAhead" label="Charge rent this many days ahead" inputmode="numeric" :error="form.fields.value.daysAhead" /><TextField v-model="v.dueDays" label="Days to pay after the period begins" inputmode="numeric" :error="form.fields.value.dueDays" /></div>
    <label class="flex items-start gap-2.5 text-sm"><input v-model="v.automatic" type="checkbox" class="mt-0.5 size-4 accent-(--ui-primary)" /><span><span class="font-medium">Make and post invoices each morning</span><span class="block text-quiet">Otherwise somebody checks them on the page Rent and bills first.</span></span></label>
    <label class="flex items-start gap-2.5 text-sm"><input v-model="v.emailBills" type="checkbox" class="mt-0.5 size-4 accent-(--ui-primary)" /><span><span class="font-medium">Email every invoice to who pays it</span><span class="block text-quiet">With each amount, and how shared costs were divided.</span></span></label>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-72 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
