<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt } from '../../../core/ui/toast'

/** Mailboxes that are read every few minutes, and what happens with their mail. */
interface Box { id: string; receiver: string; use: string; address: string; host: string; port: number; username: string; error: string | null; checkedAt: string | null; nextAt: string | null }
interface Mail { sender: string | null; subject: string | null; outcome: string; at: string }
const api = '/api/mailboxes'
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['mailboxes'], queryFn: () => get<{ uses: { key: string; title: string }[]; mailboxes: Box[] }>(api), refetchInterval: 15_000 })
const refresh = () => client.invalidateQueries({ queryKey: ['mailboxes'] })
const form = reactive(useForm())
const editing = ref<{ id: string | null; receiver: string; address: string; host: string; port: string; username: string; password: string }>()
function edit(b?: Box) {
  form.fields = {}
  form.problem = ''
  const free = data.value!.uses.find((u) => !data.value!.mailboxes.some((m) => m.receiver === u.key))
  editing.value = b ? { ...b, port: String(b.port), password: '' } : { id: null, receiver: free?.key ?? '', address: '', host: '', port: '993', username: '', password: '' }
}
const save = () => form.submit(async () => {
  const e = editing.value!
  const wish = { receiver: e.receiver, address: e.address, host: e.host, port: Number(e.port) || null, username: e.username || e.address, password: e.password }
  await (e.id ? put(`${api}/${e.id}`, wish) : post(api, wish))
  editing.value = undefined
  await refresh()
})
const checkNow = async (b: Box) => { if (await attempt(() => post(`${api}/${b.id}/check`), 'Looking for new mail')) await refresh() }
const removing = ref<Box>()
const take = async () => { const b = removing.value!; removing.value = undefined; if (await attempt(() => remove(`${api}/${b.id}`), 'Mailbox removed')) await refresh() }
const shown = ref<Box>()
const mails = ref<Mail[]>()
async function show(b: Box) { mails.value = undefined; shown.value = b; await attempt(async () => { mails.value = await get<Mail[]>(`${api}/${b.id}/mails`) }) }
</script>

<template>
  <div class="max-w-3xl">
    <PageHeader title="Mailboxes" note="New mail is read every 5 minutes. Nothing in the mailbox is changed, and mail from before it was connected stays out."><UButton v-if="data?.uses.length" icon="i-lucide-plus" @click="edit()">Add a mailbox</UButton></PageHeader>
    <div v-if="!data" class="h-24 animate-pulse rounded-xl bg-raised" />
    <p v-else-if="!data.uses.length" class="panel p-4 text-sm">None of your parts of the app reads mail.</p>
    <p v-else-if="!data.mailboxes.length" class="panel p-4 text-sm text-quiet">No mailbox yet. Give each use a mailbox of its own, not one that a person reads.</p>
    <ul v-else class="space-y-3">
      <li v-for="b in data.mailboxes" :key="b.id" class="panel p-4 text-sm">
        <div class="flex flex-wrap items-start justify-between gap-3">
          <div class="min-w-0"><h2 class="font-semibold break-words">{{ b.address }}</h2><p>{{ b.use }}</p><p class="text-quiet">{{ b.checkedAt ? `Read ${formatMoment(b.checkedAt)}` : 'Not read yet' }}</p></div>
          <UBadge :color="b.error ? 'error' : 'success'" variant="subtle" class="rounded-full">{{ b.error ? 'Not working' : 'Works' }}</UBadge>
        </div>
        <p v-if="b.error" role="alert" class="mt-2 text-bad">{{ b.error }}</p>
        <div class="mt-3 flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" @click="checkNow(b)">Read now</UButton><UButton size="sm" color="neutral" variant="outline" @click="show(b)">Last mails</UButton><UButton size="sm" color="neutral" variant="outline" @click="edit(b)">Change</UButton><UButton size="sm" color="neutral" variant="ghost" @click="removing = b">Remove</UButton></div>
      </li>
    </ul>

    <ModalDialog v-if="editing" :title="editing.id ? 'Change mailbox' : 'Add a mailbox'" @close="editing = undefined">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <FormField v-slot="x" label="What to do with its mail" required :error="form.fields.receiver"><select :id="x.id" v-model="editing.receiver" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option v-for="u in data!.uses" :key="u.key" :value="u.key">{{ u.title }}</option></select></FormField>
        <TextField v-model="editing.address" label="Email address" type="email" required :error="form.fields.address" />
        <div class="grid gap-4 sm:grid-cols-[1fr_7rem]"><TextField v-model="editing.host" label="Mail server (IMAP)" required help="Such as imap.example.com" :error="form.fields.host" /><TextField v-model="editing.port" label="Port" inputmode="numeric" :error="form.fields.port" /></div>
        <TextField v-model="editing.username" label="User name" help="Leave empty when it is the email address." :error="form.fields.username" />
        <TextField v-model="editing.password" label="Password" type="password" autocomplete="off" :help="editing.id ? 'Leave empty to keep it.' : 'Kept encrypted. Many services give you a password just for apps.'" :error="form.fields.password" />
        <p v-if="form.problem && !Object.keys(form.fields).length" role="alert" class="text-bad">{{ form.problem }}</p>
        <UButton type="submit" :loading="form.busy">Try and save</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="removing" title="Remove this mailbox?" @close="removing = undefined">
      <p>{{ removing.address }} is not read any more. The mail in it stays, and so does everything that came from it.</p>
      <div class="mt-4 flex gap-2"><UButton color="error" @click="take">Remove</UButton><UButton color="neutral" variant="outline" @click="removing = undefined">Keep it</UButton></div>
    </ModalDialog>
    <ModalDialog v-if="shown" :title="`Last mails of ${shown.address}`" wide @close="shown = undefined">
      <div v-if="!mails" class="h-16 animate-pulse rounded-lg bg-raised" />
      <p v-else-if="!mails.length" class="text-quiet">Nothing arrived yet.</p>
      <ul v-else class="divide-y divide-line text-sm"><li v-for="(m, i) in mails" :key="i" class="py-2.5"><p class="font-medium break-words">{{ m.subject || 'No subject' }}</p><p class="break-words text-quiet">{{ m.sender ?? 'Unknown sender' }}, {{ formatMoment(m.at) }}</p><p class="break-words">{{ m.outcome }}</p></li></ul>
    </ModalDialog>
  </div>
</template>
