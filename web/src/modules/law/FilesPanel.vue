<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { post, put, send } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can, company } from '../../core/session'
import { useForm } from '../../core/ui/form'
import LawForm from './LawForm.vue'
import LetterPrint from './LetterPrint.vue'
import UploadFile from './UploadFile.vue'
import { FILES, useChoices, words, type FileEntry, type MatterProps } from './office'

const props = defineProps<MatterProps>()
const worker = can('law.matter.work')
const { data: templates } = useChoices('law.template', can('law.template.view'))
const form = useForm()
const link = ref<string | null>(null)
const printing = ref<{ file: FileEntry; body: string } | null>(null)
async function share(file: FileEntry) {
  if (await form.submit(() => put(`${props.path}/files/${file.id}`, { shared: !file.shared }))) await props.refresh()
}
async function sendLink(endpoint: string) {
  if (await form.submit(async () => { link.value = (await post<{ url: string | null }>(props.path + endpoint)).url })) await props.refresh()
}
async function print(file: FileEntry) {
  await form.submit(async () => {
    printing.value = { file, body: await (await send('GET', `${props.path}/files/${file.id}`)).text() }
    await nextTick()
    window.print()
    printing.value = null
  })
}
</script>
<template>
  <div class="space-y-4">
    <h2 class="font-semibold">Letters and files</h2>
    <details v-if="worker && templates?.length && record.values.state !== 'DECLINED'" class="rounded-md border border-line p-3">
      <summary class="cursor-pointer font-medium">Make a letter</summary>
      <LawForm class="mt-3" label="Save letter" :fields="[{ key: 'templateId', label: 'Template', options: templates, required: true }, { key: 'name', label: 'File name' }, { key: 'engagement', label: 'Ask for a signature', type: 'checkbox' }, { key: 'shared', label: 'Show on client page', type: 'checkbox' }]" :save="async (v) => { await post(path + '/letters', { name: words(v.name), templateId: words(v.templateId), engagement: !!v.engagement, shared: !!v.shared }); await refresh() }" />
    </details>
    <details v-if="worker" class="rounded-md border border-line p-3"><summary class="cursor-pointer font-medium">Upload an office file</summary><UploadFile class="mt-3" :path="path + '/files'" label="Upload file" @saved="refresh" /></details>
    <p v-if="!data.documents.length" class="text-quiet">No letters or files yet.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="f in data.documents" :key="f.id" class="space-y-2 py-3">
        <a :href="`${path}/files/${f.id}`" class="link font-medium wrap-anywhere">{{ f.name }}</a>
        <p class="text-quiet">{{ FILES[f.kind] }}<template v-if="f.number"> · {{ f.number }}</template><template v-if="f.shared"> · Shared with client</template></p>
        <p v-if="f.acceptedAt" class="text-success wrap-anywhere">Signed by {{ f.acceptedBy }} · {{ formatMoment(f.acceptedAt) }}</p>
        <p v-else-if="f.revokedAt" class="text-quiet">Link replaced</p><p v-else-if="f.sentAt" class="text-warning">Waiting for signature</p>
        <div class="flex flex-wrap gap-x-4 gap-y-2">
          <button v-if="f.kind === 'LETTER' || f.kind === 'ENGAGEMENT'" type="button" class="link" :disabled="form.busy.value" @click="print(f)">Print letter</button>
          <button v-if="worker && (f.kind === 'LETTER' || f.kind === 'UPLOAD' || f.kind === 'ENGAGEMENT' && f.acceptedAt)" type="button" class="link" :disabled="form.busy.value" @click="share(f)">{{ f.shared ? 'Stop sharing' : 'Share with client' }}</button>
          <button v-if="worker && f.kind === 'ENGAGEMENT' && !f.acceptedAt && !f.revokedAt" type="button" class="link" :disabled="form.busy.value" @click="sendLink('/letters/' + f.id + '/send')">{{ f.sentAt ? 'Show signing link' : 'Send for signature' }}</button>
        </div>
      </li>
    </ul>
    <div v-if="worker && ['OPEN', 'WAITING', 'CLOSED'].includes(String(record.values.state))" class="space-y-2 border-t border-line pt-4">
      <h3 class="font-semibold">Client page</h3>
      <div class="flex flex-wrap gap-2">
        <UButton size="sm" :loading="form.busy.value" @click="sendLink('/portal/send')">Email client page</UButton>
        <UButton v-if="data.portalOpen" size="sm" color="neutral" variant="outline" :disabled="form.busy.value" @click="sendLink('/portal/rotate')">Replace link</UButton>
        <UButton v-if="data.portalOpen" size="sm" color="neutral" variant="outline" :disabled="form.busy.value" @click="sendLink('/portal/disable')">Turn off client page</UButton>
      </div>
    </div>
    <a v-if="link" class="link inline-block" :href="link" target="_blank" rel="noopener noreferrer">Open link sent to client</a>
    <p v-if="form.problem.value" class="text-bad" role="alert">{{ Object.values(form.fields.value)[0] || form.problem.value }}</p>
    <LetterPrint v-if="printing" :company="company?.name || ''" :number="printing.file.number || ''" :name="printing.file.name" :text="printing.body" :signed="printing.file.acceptedBy" :signature="printing.file.signature" />
  </div>
</template>
