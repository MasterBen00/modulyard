<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Page { active: boolean; intro: string | null; tellId: string | null; tellName: string | null; papers: string[]; path: string }
const PAPERS = { REGISTRATION: 'Company registration', TAX: 'Tax paper', LICENCE: 'Licence', INSURANCE: 'Insurance', QUALITY: 'Quality certificate', BANK: 'Proof of the bank account', CONDUCT: 'Signed code of conduct' }
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['purchasing-sign-up'], queryFn: () => get<Page>('/api/purchasing/sign-up') })
const values = ref<Page | null>(null)
watch(data, (d) => { if (d) values.value = { ...d, papers: [...d.papers] } }, { immediate: true })
const form = useForm()
const origin = location.origin
async function save() {
  if (await form.submit(() => put('/api/purchasing/sign-up', values.value!))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['purchasing-sign-up'] })
}
</script>

<template>
  <form v-if="values && data" class="panel mt-6 max-w-2xl space-y-5 p-5 sm:p-6" novalidate aria-label="Supplier sign-up" @submit.prevent="save">
    <h2 class="font-semibold">Supplier sign-up</h2>
    <p class="text-sm text-quiet">A page where companies ask to become your supplier. You decide under Supplier applications.</p>
    <label class="flex min-h-9 items-center gap-2"><input v-model="values.active" type="checkbox" class="size-4" />The page is on</label>
    <p v-if="data.active" class="text-sm break-all"><a :href="data.path" target="_blank" rel="noopener" class="link">{{ origin }}{{ data.path }}</a></p>
    <FormField v-slot="x" label="Text at the top" :error="form.fields.value.intro"><textarea :id="x.id" v-model="values.intro" class="input min-h-20" rows="3" maxlength="2000" /></FormField>
    <FormField v-slot="x" label="Who hears about a new request" :error="form.fields.value.tellId"><LinkInput :id="x.id" v-model="values.tellId" link-to="platform.member" :label="values.tellName ?? ''" /></FormField>
    <fieldset><legend class="text-sm font-medium">Papers they must show before the first order</legend>
      <div class="mt-2 grid grid-cols-1 gap-x-4 sm:grid-cols-2"><label v-for="(title, key) in PAPERS" :key="key" class="flex min-h-9 items-center gap-2 text-sm"><input v-model="values.papers" type="checkbox" :value="key" class="size-4" />{{ title }}</label></div>
    </fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
