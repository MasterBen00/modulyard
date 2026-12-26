<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post, remove } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** Puts a saved report on other pages: open for everybody, or for one customer at a time. */
interface Chart { id: string; title: string; address: string; secret: string | null; per: string | null; inPortal: boolean; madeBy: string; mine: boolean }
interface Sheet { charts: Chart[]; choices: { field: string; title: string; contact: boolean }[] }
const props = defineProps<{ report: string; name: string }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
const path = `/api/saved-reports/${props.report}/outside`
const key = ['outside', props.report]
const { data } = useQuery({ queryKey: key, queryFn: () => get<Sheet>(path) })
const title = ref(props.name)
const per = ref('')
const inPortal = ref(false)
const form = useForm()
const customer = () => data.value?.choices.find((c) => c.field === per.value)?.contact ?? false
const add = () => form.submit(async () => { client.setQueryData(key, await post<Sheet>(path, { title: title.value, per: per.value || null, inPortal: inPortal.value && customer() })) })
const stop = (c: Chart) => attempt(async () => { await remove(`${path}/${c.id}`); await client.invalidateQueries({ queryKey: key }) }, 'The chart is not shown outside any more')
const frame = (c: Chart) => `<iframe src="${c.address}${c.per ? '?for=…&until=…&sign=…' : ''}" title="${c.title.replace(/&/g, '&amp;').replace(/"/g, '&quot;')}" style="border:0;width:100%;height:420px"></iframe>`
const copy = (text: string) => navigator.clipboard.writeText(text).then(() => toast('Copied'), () => toast('Copying did not work. Select the text and copy it.', true))
const named = (c: Chart) => data.value!.choices.find((x) => x.field === c.per)?.title ?? c.per
</script>

<template>
  <ModalDialog title="Show it on other pages" wide @close="emit('close')">
    <div class="space-y-5 text-sm">
      <p>The chart stays up to date and is made with your rights. It stops when you lose the right to share, or to see these records.</p>
      <ul v-if="data?.charts.length" class="space-y-3" aria-label="Shown outside">
        <li v-for="c in data.charts" :key="c.id" class="rounded-lg border border-line p-4">
          <div class="flex flex-wrap items-start justify-between gap-2"><div class="min-w-0"><p class="font-medium break-words">{{ c.title }}</p><p class="text-quiet">{{ c.per ? `One at a time, by ${named(c)}${c.inPortal ? '. Customers see it on their own page' : ''}` : 'Everybody with the address' }}. Shared by {{ c.madeBy }}.</p></div>
            <div class="flex gap-1"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy(frame(c))">Copy for a page</UButton><UButton size="sm" color="neutral" variant="ghost" @click="stop(c)">Stop</UButton></div></div>
          <p class="mt-3 rounded-lg bg-raised p-3 font-mono text-xs break-all select-all">{{ frame(c) }}</p>
          <details v-if="c.secret" class="mt-3"><summary class="cursor-pointer">How your own program makes the address</summary>
            <ol class="mt-2 list-decimal space-y-1 pl-5"><li><code>for</code> is the id of the record, and <code>until</code> is when the address ends, in seconds since 1970.</li><li><code>sign</code> is the HMAC-SHA256 of <code>for.until</code>, in hexadecimal, made with the secret. Do this on your server, never in the page.</li></ol>
            <p class="mt-2">Secret: <span class="font-mono text-xs break-all select-all">{{ c.secret }}</span></p>
          </details>
        </li>
      </ul>
      <form class="space-y-4 border-t border-line pt-5" novalidate @submit.prevent="add">
        <TextField v-model="title" label="Title on the page" maxlength="120" :error="form.fields.value.title" />
        <FormField v-slot="x" label="Who sees what" :error="form.fields.value.per"><select :id="x.id" v-model="per" class="input"><option value="">Everybody with the address sees all of it</option><option v-for="c in data?.choices" :key="c.field" :value="c.field">Only the records of one: {{ c.title }}</option></select></FormField>
        <label v-if="customer()" class="flex cursor-pointer items-center gap-3"><input v-model="inPortal" type="checkbox" />Show it to customers on their own page</label>
        <p v-if="!per" class="text-quiet">Nobody signs in to see it, so share only what everybody may know.</p>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make an address</UButton>
      </form>
    </div>
  </ModalDialog>
</template>
