<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { typesQuery } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { api, useRefresh } from './documents'

const props = defineProps<{ id: string; mayEdit: boolean }>()
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['documents', 'links', props.id]), queryFn: () => get<{ id: string; type: string; title: string; record: string; name: string }[]>(`${api}/${props.id}/links`) })
const types = useQuery(typesQuery)
const choices = computed(() => (types.data.value ?? []).filter((t) => !t.key.startsWith('documents.')).sort((a, b) => a.title.localeCompare(b.title)))
const adding = ref(false)
const type = ref('')
const record = ref<string | null>(null)
const form = useForm()
function start() {
  type.value = ''
  record.value = null
  adding.value = true
}
async function add() {
  if (!(await form.submit(() => post(`${api}/${props.id}/links`, { type: type.value, id: record.value })))) return
  adding.value = false
  await refresh()
}
async function drop(link: string) {
  if (await attempt(() => remove(`${api}/${props.id}/links/${link}`), 'Link removed')) await refresh()
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Belongs to">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Belongs to</h2><UButton v-if="mayEdit" size="sm" color="neutral" variant="outline" @click="start">Add record</UButton></div>
    <USkeleton v-if="!data" class="h-8" aria-label="Loading" />
    <p v-else-if="!data.length" class="text-quiet">Tie this document to a customer, order or any other record.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="l in data" :key="l.id" class="flex items-center gap-2 py-1.5"><span class="min-w-0 flex-1"><RouterLink :to="`/r/${l.type}/${l.record}`" class="link block truncate">{{ l.name }}</RouterLink><span class="text-quiet">{{ l.title }}</span></span><UButton v-if="mayEdit" size="sm" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove the link to ${l.name}`" @click="drop(l.id)" /></li>
    </ul>
    <ModalDialog v-if="adding" title="Tie to a record" @close="adding = false">
      <form class="space-y-4" novalidate @submit.prevent="add">
        <FormField v-slot="x" label="Kind of record" required><select :id="x.id" v-model="type" class="input" @change="record = null"><option value="" disabled>Choose a kind</option><option v-for="t in choices" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
        <FormField v-if="type" v-slot="x" label="Record" required><LinkInput :id="x.id" :key="type" v-model="record" :link-to="type" /></FormField>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value" :disabled="!record">Add</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
