<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import { rolesQuery } from './access'

interface Settings { active: boolean; issuer: string | null; clientId: string | null; hasSecret: boolean; domains: string[]; roleId: string | null; required: boolean; directory: boolean; directoryAt: string | null; signInAddress: string; backAddress: string; directoryAddress: string; kind: 'OIDC' | 'SAML'; metadata: string | null; samlIssuer: string | null; samlName: string; samlBack: string }
const client = useQueryClient()
const key = ['company-sign-in']
const { data, error } = useQuery({ queryKey: key, queryFn: () => get<Settings>('/api/company/sign-in') })
const roles = useQuery(rolesQuery)
const choices = computed(() => roles.data.value?.roles.filter((r) => !r.owner) ?? [])
const form = useForm()
const v = reactive({ active: false, issuer: '', clientId: '', secret: '', domains: '', roleId: '', required: false, kind: 'OIDC' as Settings['kind'], metadata: '' })
// Only once, and after saving: a new key for the directory must not empty what is being typed.
const fill = (s: Settings) => Object.assign(v, { active: s.active, issuer: s.issuer ?? '', clientId: s.clientId ?? '', secret: '', domains: s.domains.join(', '), roleId: s.roleId ?? '', required: s.required, kind: s.kind, metadata: s.metadata ?? '' })
const stop = watch(data, (s) => { if (s) { fill(s); queueMicrotask(() => stop()) } }, { immediate: true })
async function save() {
  if (await form.submit(async () => { const s = await put<Settings>('/api/company/sign-in', { ...v, domains: v.domains.split(/[\s,;]+/), roleId: v.roleId || null, secret: v.secret || null, metadata: v.metadata || null })
    client.setQueryData(key, s)
    fill(s)
  })) toast('Saved')
}
const token = ref('')
const makeKey = () => attempt(async () => {
  token.value = (await post<{ token: string }>('/api/company/sign-in/directory')).token
  await client.invalidateQueries({ queryKey: key })
})
const stopKey = async () => { await attempt(() => remove('/api/company/sign-in/directory'), 'The directory has no access any more'); token.value = ''; await client.invalidateQueries({ queryKey: key }) }
const copy = (text: string) => attempt(() => navigator.clipboard.writeText(text), 'Copied')
</script>

<template>
  <PageHeader title="Company sign-in" note="People use the account they already have at work." />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full max-w-2xl rounded-xl" />
  <template v-else>
    <form class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <h2 class="font-semibold">Your sign-in service</h2>
      <FormField v-slot="x" label="It speaks"><select :id="x.id" v-model="v.kind" class="input"><option value="OIDC">OpenID Connect, the usual choice</option><option value="SAML">SAML 2.0</option></select></FormField>
      <template v-if="v.kind === 'SAML'">
        <p class="text-sm text-quiet">Add an app with SAML 2.0 in Microsoft Entra ID, Okta, Google Workspace, ADFS or another service, and give it these two. The email address, or an ID that never changes, has to be the name of a person, and the statement has to be signed.</p>
        <p class="text-sm">Our name there (entity ID), which is also the address of our description:</p>
        <p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 text-sm break-all">{{ data.samlName }}</code><UButton type="button" color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy our name" @click="copy(data.samlName)" /></p>
        <p class="text-sm">Return address (assertion consumer service):</p>
        <p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 text-sm break-all">{{ data.samlBack }}</code><UButton type="button" color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy the return address" @click="copy(data.samlBack)" /></p>
        <FormField v-slot="x" label="Description of the service (metadata)" :error="form.fields.value.metadata" :help="data.samlIssuer ? `Connected with ${data.samlIssuer}. With an address, new certificates are found by themselves.` : 'Its address, or the whole XML. With an address, new certificates are found by themselves.'"><textarea :id="x.id" v-model="v.metadata" class="input min-h-24" placeholder="https://" :aria-describedby="x.describedby" /></FormField>
      </template>
      <template v-else>
      <p class="text-sm text-quiet">Any service with OpenID Connect works, such as Microsoft Entra ID, Google Workspace, Okta or Keycloak. Add an app of the kind “web” there, and give it this return address:</p>
      <p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 text-sm break-all">{{ data.backAddress }}</code><UButton type="button" color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy the return address" @click="copy(data.backAddress)" /></p>
      <TextField v-model="v.issuer" label="Address of the service (issuer)" placeholder="https://" help="Such as https://accounts.google.com" :error="form.fields.value.issuer" />
      <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="v.clientId" label="Client ID" autocomplete="off" :error="form.fields.value.clientId" /><TextField v-model="v.secret" label="Client secret" type="password" autocomplete="new-password" :placeholder="data.hasSecret ? 'Kept, not shown' : ''" :error="form.fields.value.secret" /></div>
      </template>
      <label class="flex min-h-9 items-center gap-3 text-sm"><input v-model="v.active" type="checkbox" />People can sign in this way</label>
      <template v-if="v.active">
        <p class="text-sm">Give your people this address:</p>
        <p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 text-sm break-all">{{ data.signInAddress }}</code><UButton type="button" color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy the sign-in address" @click="copy(data.signInAddress)" /></p>
        <label class="flex items-start gap-3 text-sm"><input v-model="v.required" type="checkbox" class="mt-0.5" /><span>Members must sign in this way<span class="block text-quiet">Owners can still use their password, so nobody is locked out when the service is down. The phone app cannot sign in this way yet.</span></span></label>
      </template>
      <h2 class="border-t border-line pt-5 font-semibold">New people</h2>
      <TextField v-model="v.domains" label="Your email addresses end with" placeholder="example.com" help="More than one with a comma between." :error="form.fields.value.domains" />
      <FormField v-slot="x" label="Somebody new gets the role" :error="form.fields.value.roleId" help="Whoever signs in with such an address for the first time becomes a member."><select :id="x.id" v-model="v.roleId" class="input" :aria-describedby="x.describedby"><option value="">Nobody joins by themselves</option><option v-for="r in choices" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
    <section class="panel mt-6 max-w-2xl space-y-4 p-5 sm:p-6" aria-label="Company directory">
      <h2 class="font-semibold">Company directory</h2>
      <p class="text-sm">The directory of your company can add people, suspend whoever leaves and put people in roles by itself (SCIM 2.0). A group there is a role here. What a role may do is still decided here, and the owner role is never touched.</p>
      <p class="text-sm">Address for the directory:</p>
      <p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 text-sm break-all">{{ data.directoryAddress }}</code><UButton color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy the directory address" @click="copy(data.directoryAddress)" /></p>
      <div v-if="token" class="space-y-2 text-sm"><p class="font-medium">Your key. It is not shown again.</p><p class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 break-all">{{ token }}</code><UButton color="neutral" variant="ghost" icon="i-lucide-copy" aria-label="Copy the key" @click="copy(token)" /></p></div>
      <p v-else-if="data.directory" class="text-sm text-quiet">{{ data.directoryAt ? `Last heard from ${formatMoment(data.directoryAt)}.` : 'The key has not been used yet.' }}</p>
      <div class="flex flex-wrap gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-key-round" @click="makeKey">{{ data.directory ? 'Make a new key' : 'Make a key' }}</UButton><UButton v-if="data.directory" color="neutral" variant="ghost" @click="stopKey">Take the access back</UButton></div>
      <p v-if="data.directory" class="text-sm text-quiet">A new key stops the old one at once. New people need an email ending from the list above.</p>
    </section>
  </template>
</template>
