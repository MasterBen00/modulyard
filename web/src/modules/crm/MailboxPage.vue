<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref, watch } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt, toast } from '../../core/ui/toast'
import { SHARES, type OwnMailChoice } from './mail'

interface Box { address: string; host: string; port: number; username: string; sent: string | null; error: string | null; checkedAt: string | null }
const api = '/api/own-mailboxes/crm'
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['own-mailbox'], queryFn: async () => (await get<{ mailbox: Box | null }>(api)), refetchInterval: 15_000 })
const choice = useQuery({ queryKey: ['own-mail-choice'], queryFn: () => get<OwnMailChoice>('/api/crm/own-mail') })
const again = () => client.invalidateQueries({ queryKey: ['own-mailbox'] })

const login = reactive(useForm())
const editing = ref(false)
const box = ref({ address: '', host: '', port: '993', username: '', password: '', sent: '' })
function edit() {
  const b = data.value?.mailbox
  if (b) box.value = { address: b.address, host: b.host, port: String(b.port), username: b.username, password: '', sent: b.sent ?? '' }
  editing.value = true
}
async function connect() {
  const b = box.value
  if (!(await login.submit(() => put(api, { ...b, port: Number(b.port) || null, username: b.username || b.address })))) return
  editing.value = false
  box.value.password = ''
  toast('Your mailbox is connected')
  await again()
}
async function drop() {
  if (confirm('Stop reading your mailbox? Emails that are already at a record stay there.') && (await attempt(() => remove(api), 'Your mailbox is not read any more'))) await again()
}
const check = async () => { if (await attempt(() => post(`${api}/check`), 'Looking for new mail')) await again() }

const rules = reactive(useForm())
const share = ref('NOTHING')
const skip = ref('')
const fill = (c: OwnMailChoice) => { share.value = c.share; skip.value = c.skip.join('\n') }
const stop = watch(choice.data, (c) => { if (c) { fill(c); queueMicrotask(() => stop()) } }, { immediate: true })
async function save() {
  if (await rules.submit(async () => fill(await put<OwnMailChoice>('/api/crm/own-mail', { share: share.value, skip: skip.value.split(/[\n,;]/) })))) toast('Saved')
}
</script>

<template>
  <div class="max-w-2xl space-y-6">
    <PageHeader title="My mailbox" note="Emails you get from customers and send to them are written at their lead, deal or contact. All your other mail is left alone and leaves no trace here." />
    <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-40 rounded-xl" aria-label="Loading" />
    <section v-else-if="data.mailbox && !editing" class="panel space-y-3 p-5 text-sm" aria-label="Mailbox">
      <div class="flex flex-wrap items-start justify-between gap-3">
        <div class="min-w-0"><h2 class="font-semibold break-words">{{ data.mailbox.address }}</h2><p class="text-quiet">{{ data.mailbox.checkedAt ? `Read ${formatMoment(data.mailbox.checkedAt)}` : 'Not read yet' }}</p></div>
        <UBadge :color="data.mailbox.error ? 'error' : 'success'" variant="subtle" class="rounded-full">{{ data.mailbox.error ? 'Not working' : 'Works' }}</UBadge>
      </div>
      <p v-if="data.mailbox.error" role="alert" class="text-bad">{{ data.mailbox.error }}</p>
      <p v-if="data.mailbox.sent">Sent mail is read from the folder “{{ data.mailbox.sent }}”.</p>
      <p v-else>The folder with your sent mail was not found, so only mail you get is read. Choose Change and enter its name.</p>
      <div class="flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" @click="check">Read now</UButton><UButton size="sm" color="neutral" variant="outline" @click="edit">Change</UButton><UButton size="sm" color="neutral" variant="ghost" @click="drop">Disconnect</UButton></div>
    </section>
    <form v-else class="panel space-y-4 p-5" novalidate aria-label="Connect your mailbox" @submit.prevent="connect">
      <TextField v-model="box.address" label="Your email address" type="email" required :error="login.fields.address" />
      <div class="grid gap-4 sm:grid-cols-[1fr_7rem]"><TextField v-model="box.host" label="Mail server (IMAP)" required help="Such as imap.example.com" :error="login.fields.host" /><TextField v-model="box.port" label="Port" inputmode="numeric" :error="login.fields.port" /></div>
      <TextField v-model="box.username" label="User name" help="Leave empty when it is the email address." :error="login.fields.username" />
      <TextField v-model="box.password" label="Password" type="password" autocomplete="off" :help="data.mailbox ? 'Leave empty to keep it.' : 'Kept encrypted. Many services give you a password just for apps.'" :error="login.fields.password" />
      <TextField v-model="box.sent" label="Folder of sent mail" help="Leave empty and we look for it." :error="login.fields.sent" />
      <p v-if="login.problem && !Object.keys(login.fields).length" role="alert" class="text-sm text-bad">{{ login.problem }}</p>
      <div class="flex gap-2"><UButton type="submit" :loading="login.busy">Try and connect</UButton><UButton v-if="editing" color="neutral" variant="outline" @click="editing = false">Cancel</UButton></div>
    </form>
    <form v-if="choice.data.value" class="panel space-y-4 p-5" novalidate aria-label="What stays private" @submit.prevent="save">
      <h2 class="font-semibold">What stays private</h2>
      <FormField v-slot="x" label="What colleagues see of a new email" :error="rules.fields.share" help="You can change it for each email later. It applies to colleagues who may open the record."><select :id="x.id" v-model="share" class="input" :aria-describedby="x.describedby"><option v-for="s in SHARES" :key="s.key" :value="s.key">{{ s.title }}</option></select></FormField>
      <FormField v-slot="x" label="Never take mail with these" :error="rules.fields.skip" help="One address or domain on each line, such as my-doctor.example."><textarea :id="x.id" v-model="skip" class="input min-h-24" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <UButton type="submit" :loading="rules.busy">Save</UButton>
    </form>
  </div>
</template>
