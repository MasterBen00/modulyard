<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One } from '../../core/records/types'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { orNull, priorities, upload, useRefresh } from './kit'

const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const asset = ref<string | null>((route.query.asset as string) || null)
const label = ref('')
const { data } = useQuery({ queryKey: computed(() => ['record', 'assets.asset', asset.value]), queryFn: () => get<One>(`/api/records/assets.asset/${asset.value}`), enabled: !!asset.value, retry: false })
watch(data, (one) => { if (one) label.value ||= one.record.values.name as string }, { immediate: true })
const title = ref('')
const detail = ref('')
const priority = ref('NORMAL')
const stopped = ref(false)
const photos = ref<File[]>([])
function add(event: Event) {
  const input = event.target as HTMLInputElement
  photos.value.push(...(input.files ?? []))
  input.value = ''
}
async function save() {
  let id = ''
  if (!await form.submit(async () => { id = (await post<{ id: string }>('/api/records/assets.request', { title: orNull(title.value), assetId: asset.value, priority: priority.value, stopped: stopped.value, detail: orNull(detail.value) })).id })) return
  // The report is in already, so a photo that fails only gets a message.
  if (await attempt(() => upload('assets.request', id, photos.value))) toast('Reported. Thank you.')
  await refresh()
  await router.replace(`/r/assets.request/${id}`)
}
</script>

<template>
  <div class="mx-auto max-w-xl">
    <PageHeader title="Report a breakdown" />
    <form class="panel space-y-4 p-4 sm:p-6" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="What is broken" required :error="form.fields.value.assetId"><LinkInput :id="x.id" v-model="asset" link-to="assets.asset" :label :invalid="x.invalid" :describedby="x.describedby" @picked="label = $event?.label ?? ''" /></FormField>
      <TextField v-model="title" label="What is wrong" required :error="form.fields.value.title" placeholder="It makes a loud noise" />
      <FormField v-slot="x" label="More about it" :error="form.fields.value.detail"><textarea :id="x.id" v-model="detail" class="input min-h-24" /></FormField>
      <FormField v-slot="x" label="Priority" :error="form.fields.value.priority"><select :id="x.id" v-model="priority" class="input"><option v-for="(name, key) in priorities" :key="key" :value="key">{{ name }}</option></select></FormField>
      <label class="flex items-start gap-3 text-sm"><input v-model="stopped" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span><span class="font-medium">It cannot be used</span><span class="block text-quiet">The hours until it works again are counted.</span></span></label>
      <div class="space-y-2">
        <FileButton label="Add photos" icon="i-lucide-camera" accept="image/*" multiple @change="add" />
        <ul v-if="photos.length" class="space-y-1 text-sm"><li v-for="(p, i) in photos" :key="i" class="flex justify-between gap-3"><span class="min-w-0 truncate">{{ p.name }}</span><button type="button" class="link shrink-0" :aria-label="`Remove ${p.name}`" @click="photos.splice(i, 1)">Remove</button></li></ul>
      </div>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Report it</UButton>
    </form>
  </div>
</template>
