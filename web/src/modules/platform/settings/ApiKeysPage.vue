<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { get, post, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt } from '../../../core/ui/toast'
import { rolesQuery } from './access'

interface Key { id: string; name: string; role: string; person: string; lastUsedAt: string | null; expiresAt: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['keys'], queryFn: () => get<Key[]>('/api/api-keys') })
const roles = useQuery(rolesQuery)
const { busy, problem, fields, submit } = useForm()
const adding = ref(false)
const made = ref('')
const form = reactive({ name: '', roleId: '', days: 90 })
const refresh = () => client.invalidateQueries({ queryKey: ['keys'] })
const add = () => submit(async () => { made.value = (await post<{ key: string }>('/api/api-keys', { ...form, days: form.days || null })).key; await refresh() })
function close() { adding.value = false; made.value = ''; form.name = '' }
const drop = async (id: string) => { await attempt(() => remove(`/api/api-keys/${id}`), 'Key removed'); await refresh() }
</script>

<template>
  <PageHeader title="API keys"><UButton icon="i-lucide-plus"   @click="problem = ''; adding = true">Add key</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-key-round" title="No API keys yet" description="A key lets another program use your records with the access of one role." class="max-w-3xl" />
  <ul v-else class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="k in data" :key="k.id" class="flex items-center justify-between gap-3 px-4 py-2.5"><span><span class="font-medium">{{ k.name }}</span>, {{ k.role }}<span class="block text-quiet">Added by {{ k.person }}. {{ k.lastUsedAt ? `Last used ${formatMoment(k.lastUsedAt)}` : 'Never used' }}. {{ k.expiresAt ? `Stops ${formatMoment(k.expiresAt)}` : 'No end date' }}.</span></span><UButton color="error" variant="ghost"   @click="drop(k.id)">Remove</UButton></li>
  </ul>
  <p class="mt-6 max-w-3xl text-sm">Send the key as <code>Authorization: Bearer &lt;key&gt;</code>. The <a href="/api/records/openapi.json" download="modulyard-openapi.json" class="link">API description</a> lists every address and field, including your custom fields. It opens in tools such as Postman.</p>
  <ModalDialog v-if="adding" title="Add key" @close="close">
    <div v-if="made" class="space-y-3 text-sm"><p>Copy this key now. It is not shown again.</p><code class="block rounded-md bg-raised p-3 break-all select-all">{{ made }}</code><UButton   @click="close">I have copied it</UButton></div>
    <form v-else class="space-y-4" novalidate @submit.prevent="add">
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <TextField v-model="form.name" label="Name" help="Such as the program that will use it." maxlength="80" :error="fields.name" />
      <FormField v-slot="f" label="Role" :error="fields.roleId"><select :id="f.id" v-model="form.roleId" class="input"><option value="" disabled>Choose…</option><option v-for="r in roles.data.value?.roles.filter((x) => !x.owner)" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
      <FormField v-slot="f" label="Works for"><select :id="f.id" v-model.number="form.days" class="input"><option :value="30">30 days</option><option :value="90">90 days</option><option :value="365">1 year</option><option :value="0">No end date</option></select></FormField>
      <UButton type="submit" icon="i-lucide-plus"  :disabled="busy">Add key</UButton>
    </form>
  </ModalDialog>
</template>
