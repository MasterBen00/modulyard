<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

interface Settings { address: string | null; queueId: string | null; queueName: string | null; formOpen: boolean; articlesOpen: boolean; confirm: boolean; survey: boolean; chatOpen: boolean; communityOpen: boolean; warnPercent: number; escalatePercent: number }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['helpdesk-settings'], queryFn: () => get<{ settings: Settings; helpPage: string; started: boolean }>('/api/m/helpdesk/settings') })
const form = useForm()
const s = ref<Settings>()
watch(data, (d) => { if (d) s.value = { ...d.settings } }, { immediate: true })
const refresh = () => client.invalidateQueries({ queryKey: ['helpdesk-settings'] })
async function save() {
  if (await form.submit(() => put('/api/m/helpdesk/settings', s.value))) toast('Saved')
  await refresh()
}
async function start() {
  if (await attempt(() => post('/api/m/helpdesk/start'), 'Ready. Change the queue, team, targets and hours as you like.')) await refresh()
}
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.helpPage), 'Copied')
const widget = computed(() => { const page = new URL(data.value!.helpPage); return `<script src="${page.origin}/chat-widget.js" data-company="${page.pathname.split('/').pop()}" async><\/script>` })
const copyWidget = () => attempt(() => navigator.clipboard.writeText(widget.value), 'Copied')
const choices = [
  { key: 'formOpen', title: 'Customers can send requests with a web form', about: 'Anyone with the address of your help page can use it.' },
  { key: 'articlesOpen', title: 'Customers can read public help articles', about: 'Drafts are never shown.' },
  { key: 'chatOpen', title: 'Customers can chat with us', about: 'On the help page, and on your website with the line below. Whoever has the page Live chats open takes them.' },
  { key: 'communityOpen', title: 'Customers can ask and answer in the open', about: 'On the help page. Nothing they write is shown before one of you made it public.' },
  { key: 'confirm', title: 'Tell customers that their request arrived', about: 'With the address where they can follow it. Automatic mail never gets this answer.' },
  { key: 'survey', title: 'Ask how it went when a ticket is solved', about: 'Once for each ticket.' },
] as const
</script>

<template>
  <PageHeader title="Help desk settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data && s" class="max-w-2xl space-y-6">
    <section v-if="!data.started" class="panel space-y-3 p-5 text-sm sm:p-6">
      <h2 class="font-semibold">Start with a ready set</h2>
      <p class="text-quiet">Office hours, reply and solution targets, a team with you in it, and one queue. You can change all of it.</p>
      <UButton icon="i-lucide-sparkles" @click="start">Set it up</UButton>
    </section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <h2 class="font-semibold">Where requests come in</h2>
      <FormField v-slot="x" label="Queue for new requests" :error="form.fields.value.queueId" help="When nobody chose another one."><LinkInput :id="x.id" v-model="s.queueId" link-to="helpdesk.queue" :label="s.queueName ?? ''" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Email address of the help desk" :error="form.fields.value.address" help="Answers from customers go here. Your mail service has to hand in what arrives; the manual says how."><input :id="x.id" v-model="s.address" type="email" class="input" autocomplete="off" placeholder="help@example.com" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <label v-for="c in choices" :key="c.key" class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="s[c.key]" type="checkbox" class="mt-0.5" /><span><span class="font-medium">{{ c.title }}</span><span class="block text-quiet">{{ c.about }}</span></span></label>
      <div v-if="data.settings.formOpen || data.settings.articlesOpen || data.settings.chatOpen || data.settings.communityOpen" class="rounded-lg border border-line p-3 text-sm">
        <p class="mb-1 font-medium">Your help page</p>
        <div class="flex flex-wrap items-center gap-2"><a :href="data.helpPage" target="_blank" class="link min-w-0 break-all">{{ data.helpPage }}</a><UButton size="xs" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
      </div>
      <div v-if="data.settings.chatOpen" class="rounded-lg border border-line p-3 text-sm">
        <p class="mb-1 font-medium">Chat button for your website</p>
        <p class="mb-2 text-quiet">Put this line into the page, just before the end.</p>
        <div class="flex items-start gap-2"><code class="min-w-0 flex-1 rounded-lg bg-raised p-2 text-xs break-all">{{ widget }}</code><UButton size="xs" color="neutral" variant="outline" icon="i-lucide-copy" @click="copyWidget">Copy</UButton></div>
      </div>
      <h2 class="border-t border-line pt-5 font-semibold">Before a target is missed</h2>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="Warn the person after, %" :error="form.fields.value.warnPercent" help="Of the time they have."><input :id="x.id" v-model.number="s.warnPercent" type="number" min="1" max="99" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Ask the team lead for help after, %" :error="form.fields.value.escalatePercent"><input :id="x.id" v-model.number="s.escalatePercent" type="number" min="1" max="99" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      </div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
</template>
