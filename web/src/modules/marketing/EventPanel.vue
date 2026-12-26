<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

interface Guest { id: string; name: string; email: string; state: 'COMING' | 'WAITING' | 'CAME'; cameAt: string | null }
const props = defineProps<{ type: RecordType; record: Rec }>()
const base = computed(() => `/api/m/marketing/events/${props.record.id}`)
const find = ref('')
const queries = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['marketing-event', props.record.id, props.record.version, find.value.includes('/') ? '' : find.value.trim()]), queryFn: () => get<{ address: string; open: boolean; coming: number; waiting: number; came: number; cancelled: number; guests: Guest[] }>(`${base.value}?find=${encodeURIComponent(find.value.includes('/') ? '' : find.value.trim())}`), placeholderData: keepPreviousData })
const again = () => queries.invalidateQueries({ queryKey: ['marketing-event', props.record.id] })
const states = { COMING: 'Comes', WAITING: 'Waits', CAME: 'Came' }
const may = computed(() => can('marketing.guest.edit') && props.record.values.state === 'PLANNED')

const door = ref<{ good: boolean; text: string }>()
async function came(path: string, body?: object) {
  try {
    door.value = { good: true, text: `${(await post<{ name: string }>(`${base.value}${path}`, body)).name} may go in` }
  } catch (e) { door.value = { good: false, text: (e as Error).message } }
  await again()
}
/** A scanner types the address of the ticket and presses Enter. */
async function scan() {
  if (!find.value.includes('/')) return
  const ticket = find.value
  find.value = ''
  await came('/door', { ticket })
}

const adding = ref(false)
const guest = ref({ name: '', email: '', phone: '' })
const { busy, problem, fields, submit } = useForm()
async function add() {
  if (!(await submit(() => post(`${base.value}/guests`, guest.value)))) return
  adding.value = false
  guest.value = { name: '', email: '', phone: '' }
  toast('Added. The ticket is on its way.')
  await again()
}
</script>

<template>
  <section v-if="data || error" class="panel space-y-3 p-4 text-sm" aria-label="Guests">
    <p v-if="error" class="text-quiet">{{ error.message }}</p>
    <template v-else-if="data">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Guests</h2><UButton v-if="may" size="sm" color="neutral" variant="outline" icon="i-lucide-user-plus" @click="adding = true">Add</UButton></div>
      <p>{{ data.coming }} coming, {{ data.came }} came<template v-if="data.waiting">, {{ data.waiting }} waiting</template><template v-if="data.cancelled">, {{ data.cancelled }} cancelled</template></p>
      <CopyAddress v-if="data.open" :address="data.address" label="Address of the event" />
      <p v-else-if="record.values.state === 'PLANNED'" class="text-quiet">Tick "People can register" and save to open the page.</p>
      <form @submit.prevent="scan"><input v-model="find" type="search" class="input" aria-label="Scan a ticket, or find a name" placeholder="Scan a ticket, or find a name" /></form>
      <p v-if="door" role="status" class="rounded-md bg-raised p-2.5 font-medium" :class="door.good ? 'text-success' : 'text-bad'">{{ door.text }}</p>
      <ul v-if="data.guests.length" class="max-h-96 divide-y divide-line overflow-y-auto">
        <li v-for="g in data.guests" :key="g.id" class="flex items-center gap-2 py-2"><RouterLink :to="`/r/marketing.guest/${g.id}`" class="min-w-0 flex-1 hover:underline"><span class="block truncate font-medium">{{ g.name }}</span><span class="block truncate text-quiet">{{ g.email }}</span></RouterLink>
          <UButton v-if="g.state === 'COMING' && may" size="sm" color="neutral" variant="outline" :aria-label="`${g.name} came`" @click="came(`/guests/${g.id}/came`)">Came</UButton><UBadge v-else color="neutral" variant="subtle" :label="states[g.state]" /></li>
      </ul>
      <p v-else class="text-quiet">{{ find ? 'Nobody found' : 'Nobody has registered yet' }}</p>
    </template>
    <ModalDialog v-if="adding" title="Add a guest" @close="adding = false">
      <form class="space-y-4" novalidate @submit.prevent="add">
        <TextField v-model="guest.name" label="Name" required maxlength="200" :error="fields.name" /><TextField v-model="guest.email" label="Email" type="email" required maxlength="254" :error="fields.email" /><TextField v-model="guest.phone" label="Phone" maxlength="40" :error="fields.phone" />
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" :loading="busy">Add and send the ticket</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
