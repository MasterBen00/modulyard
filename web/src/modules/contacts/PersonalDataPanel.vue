<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { download, get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Overview { parts: { title: string; rows: number; erased: boolean }[]; open: string[] }
const path = `/api/contacts/${props.record.id}/personal-data`
const client = useQueryClient()
const shown = ref(false)
const erasing = ref(false)
const busy = ref(false)
const name = ref('')
const form = useForm()
const { data, error } = useQuery({ queryKey: ['personal-data', props.record.id], queryFn: () => get<Overview>(path), enabled: shown })
async function save() {
  busy.value = true
  await attempt(() => download('GET', `${path}/export`, undefined, 'personal data.zip'))
  busy.value = false
}
async function erase() {
  if (!(await form.submit(() => post(`${path}/erase`, { name: name.value })))) return
  erasing.value = false
  toast('Personal data erased')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="can('contacts.personal_data.manage') && record.values.name !== 'Erased person'" class="panel p-4 text-sm" aria-label="Personal data">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-shield-user" class="size-4 text-quiet" />Personal data</h2>
    <p class="mt-1 text-quiet">When somebody asks what you know about them, or wants to be forgotten.</p>
    <UButton v-if="!shown" class="mt-3" color="neutral" variant="outline" @click="shown = true">See what is stored</UButton>
    <p v-else-if="error" role="alert" class="mt-3 text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p v-if="!data.parts.length" class="mt-3">Only this contact itself.</p>
      <ul v-else class="mt-3 divide-y divide-line">
        <li v-for="p in data.parts" :key="p.title" class="flex justify-between gap-3 py-1.5"><span>{{ p.title }} <span class="text-quiet">({{ p.rows }})</span></span><span class="shrink-0 text-quiet">{{ p.erased ? 'Erased' : 'Kept, no name' }}</span></li>
      </ul>
      <p v-for="o in data.open" :key="o" class="mt-2 text-warning">{{ o }}</p>
      <div class="mt-3 flex flex-wrap gap-2">
        <UButton color="neutral" variant="outline" icon="i-lucide-download" :loading="busy" @click="save">Download it all</UButton>
        <UButton color="error" variant="outline" :disabled="data.open.length > 0" @click="erasing = true">Erase</UButton>
      </div>
    </template>
    <ModalDialog v-if="erasing" title="Erase this person's data?" @close="erasing = false">
      <p>This cannot be undone. The name, phone, email, addresses, notes, comments, files and history go. Invoices, orders and signed contracts stay, because the books and the law need them; an address printed on them stays too.</p>
      <form class="mt-4 space-y-4" novalidate @submit.prevent="erase">
        <TextField v-model="name" :label="`Write “${record.values.name}” to confirm`" :error="form.fields.value.name" />
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" color="error" :loading="form.busy.value">Erase for good</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
