<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can } from '../../core/session'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import AccessSection from './AccessSection.vue'
import CompareDialog from './CompareDialog.vue'
import FileView from './FileView.vue'
import KeepingSection from './KeepingSection.vue'
import LinksSection from './LinksSection.vue'
import SuggestDialog from './SuggestDialog.vue'
import SharedSection from './SharedSection.vue'
import BlackOutDialog from './BlackOutDialog.vue'
import ViewDialog from './ViewDialog.vue'
import VersionDialog from './VersionDialog.vue'
import { aboutQuery, api, sizeText, useRefresh, type Version } from './documents'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const { data, error } = useQuery(computed(() => aboutQuery(props.record.id)))
const blacking = ref(false)
const newest = computed(() => data.value?.versions[0])
const reviewing = computed(() => props.record.values.state === 'REVIEW')
const changeable = computed(() => !!data.value?.mayEdit && !props.record.archived && !reviewing.value)

const suggesting = ref(false)
// Asked again when the words of a new file are there.
const helper = useQuery({ queryKey: computed(() => ['documents', 'suggestions', props.record.id, newest.value?.id, newest.value?.textState]), queryFn: () => get<{ ready: boolean }>(`${api}/${props.record.id}/suggestions`), enabled: computed(() => changeable.value && newest.value?.textState === 'READY'), retry: false })
const viewing = ref<Version | null>(null)
const dialog = ref<'version' | 'compare' | 'refuse' | 'delete' | null>(null)
const all = ref(false)
const shown = computed(() => (all.value ? data.value?.versions : data.value?.versions.slice(0, 4)) ?? [])

async function restore(version: Version) {
  if (await attempt(() => post(`${api}/${props.record.id}/versions/${version.number}/restore`), `Version ${version.number} is the newest again`)) await refresh()
}
const note = ref('')
const form = useForm()
async function decide(approved: boolean) {
  if (!(await form.submit(() => post(`${api}/${props.record.id}/decide`, { approved, note: note.value })))) return
  dialog.value = null
  await refresh()
}
async function deleteNow() {
  if (!(await attempt(() => remove(`${api}/${props.record.id}`), 'Deleted for good'))) return
  dialog.value = null
  await router.replace('/documents/bin')
  await refresh()
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data || !newest" class="h-80 rounded-xl" aria-label="Loading" />
  <template v-else>
    <section class="panel p-4 text-sm" aria-label="File">
      <FileView :version="newest" />
      <p class="mt-3 truncate font-medium" :title="newest.fileName">{{ newest.fileName }}</p>
      <p class="text-quiet">{{ sizeText(newest.size) }}, version {{ newest.number }}</p>
      <div class="mt-3 flex flex-wrap gap-2">
        <UButton color="neutral" variant="outline" icon="i-lucide-maximize-2" @click="viewing = newest">Open</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-download" external :to="`${api}/versions/${newest.id}/file`">Download</UButton>
        <UButton v-if="changeable" color="neutral" variant="outline" icon="i-lucide-upload" @click="dialog = 'version'">New version</UButton>
        <UButton v-if="changeable && helper.data.value?.ready" color="neutral" variant="outline" icon="i-lucide-sparkles" @click="suggesting = true">Suggest details</UButton>
        <UButton v-if="can('documents.document.create') && /\.(pdf|docx|xlsx|pptx|odt|ods|odp)$/i.test(newest.fileName)" color="neutral" variant="outline" icon="i-lucide-square-dashed-mouse-pointer" @click="blacking = true">Black out parts</UButton>
        <UButton v-if="record.archived && data.mayDelete" color="error" variant="outline" icon="i-lucide-trash-2" @click="dialog = 'delete'">Delete for good</UButton>
      </div>
    </section>

    <section v-if="data.mayDecide" class="panel p-4 text-sm" aria-label="Review">
      <h2 class="font-semibold">This document waits for your review</h2>
      <p class="mt-1 mb-3 text-quiet">Read version {{ newest.number }}, then decide.</p>
      <p v-if="form.problem.value && dialog !== 'refuse'" role="alert" class="mb-3 text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton icon="i-lucide-check" :loading="form.busy.value" @click="note = ''; decide(true)">Approve</UButton><UButton color="neutral" variant="outline" @click="note = ''; dialog = 'refuse'">Ask for changes</UButton></div>
    </section>

    <section class="panel p-4 text-sm" aria-label="File versions">
      <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">File versions</h2><UButton v-if="data.versions.length > 1" size="sm" color="neutral" variant="outline" @click="dialog = 'compare'">Compare</UButton></div>
      <ol class="divide-y divide-line">
        <li v-for="v in shown" :key="v.id" class="py-2">
          <div class="flex items-center gap-1">
            <button type="button" class="link min-w-0 flex-1 truncate text-left" @click="viewing = v">Version {{ v.number }}</button>
            <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-download" external :to="`${api}/versions/${v.id}/file`" :aria-label="`Download version ${v.number}`" />
            <UButton v-if="changeable && v !== newest" size="sm" color="neutral" variant="ghost" @click="restore(v)">Restore<span class="sr-only"> version {{ v.number }}</span></UButton>
          </div>
          <p v-if="v.note" class="break-words">{{ v.note }}</p>
          <p class="text-quiet">{{ v.person ?? 'The system' }}, {{ formatMoment(v.at) }}</p>
        </li>
      </ol>
      <button v-if="data.versions.length > 4" type="button" class="link mt-2" @click="all = !all">{{ all ? 'Show fewer' : `Show all ${data.versions.length} versions` }}</button>
    </section>

    <AccessSection :id="record.id" :name="String(record.values.name)" :archived="record.archived" />
    <LinksSection :id="record.id" :may-edit="data.mayEdit && !record.archived" />
    <KeepingSection :id="record.id" />
    <SharedSection v-if="data.mayShare" :id="record.id" :name="String(record.values.name)" :archived="record.archived" />

    <SuggestDialog v-if="suggesting" :record @close="suggesting = false" />
    <BlackOutDialog v-if="blacking" :version="newest.id" @close="blacking = false" />
    <ViewDialog v-if="viewing" :version="viewing" @close="viewing = null" />
    <VersionDialog v-if="dialog === 'version'" :id="record.id" @close="dialog = null" />
    <CompareDialog v-if="dialog === 'compare'" :versions="data.versions" @close="dialog = null" />
    <ModalDialog v-if="dialog === 'refuse'" title="Ask for changes" @close="dialog = null">
      <form class="space-y-4" novalidate @submit.prevent="decide(false)">
        <FormField v-slot="x" label="What should change?" required :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-24" maxlength="2000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="form.problem.value && !form.fields.value.note" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send back</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'delete'" title="Delete for good?" @close="dialog = null">
      <p class="mb-4 text-sm">All versions, links and rules of this document are deleted. Nobody can bring it back.</p>
      <UButton color="error" @click="deleteNow">Delete for good</UButton>
    </ModalDialog>
  </template>
</template>
