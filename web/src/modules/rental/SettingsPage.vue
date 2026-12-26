<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['rental', 'settings'], queryFn: () => get<{ terms: string | null; early: string; quoteDays: number; opens: string; online: boolean; onlineNote: string | null }>('/api/rental/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ terms: '', early: 'RECALCULATE', quoteDays: '7', opens: '09:00', online: false, onlineNote: '' })
const address = computed(() => `${location.origin}/rent/${me.value?.companyId}`)
watch(data, (d) => { if (d) v.value = { ...d, terms: d.terms ?? '', onlineNote: d.onlineNote ?? '', quoteDays: String(d.quoteDays) } }, { immediate: true })
async function save() {
  if (!(await form.submit(() => put('/api/rental/settings', { ...v.value, quoteDays: /^\d{1,4}$/.test(v.value.quoteDays.trim()) ? Number(v.value.quoteDays) : 0 })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['rental'] })
}
</script>

<template>
  <PageHeader title="Rental settings" note="They count for new contracts. A signed contract keeps its own." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <FormField v-slot="x" label="Terms" help="Printed on every quote and contract." :error="form.fields.value.terms"><textarea :id="x.id" v-model="v.terms" class="input min-h-40" maxlength="50000" /></FormField>
    <FormField v-slot="x" label="When something comes back early" :error="form.fields.value.early"><select :id="x.id" v-model="v.early" class="input"><option value="RECALCULATE">Calculate the price again for the shorter time</option><option value="KEEP">Keep the agreed price</option></select></FormField>
    <div class="grid grid-cols-2 gap-4"><TextField v-model="v.quoteDays" label="A quote counts for, in days" inputmode="numeric" :error="form.fields.value.quoteDays" /><TextField v-model="v.opens" label="Usual time of day" type="time" :error="form.fields.value.opens" /></div>
    <fieldset class="space-y-3 border-t border-line pt-5">
      <legend class="sr-only">Page for customers</legend>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.online" type="checkbox" class="mt-0.5"><span><span class="font-medium">Customers can ask for a rental online</span><span class="block text-quiet">They see what is free on their days and get a quote by email. Only accepting it there keeps the place. Tick "Customers can ask for it online" on each item to show it.</span></span></label>
      <template v-if="v.online">
        <p class="text-sm">The address of the page: <a :href="address" target="_blank" class="link break-all">{{ address }}</a></p>
        <FormField v-slot="x" label="Words at the top of the page" :error="form.fields.value.onlineNote"><textarea :id="x.id" v-model="v.onlineNote" class="input min-h-20" maxlength="2000" /></FormField>
      </template>
    </fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
