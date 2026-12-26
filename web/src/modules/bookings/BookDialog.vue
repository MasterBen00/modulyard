<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import FreeTimes from './FreeTimes.vue'
import { longDay, useRefresh, type Free } from './times'
import WhyNot from './WhyNot.vue'

/** A new booking at the desk, or someone who is standing there now. */
const props = defineProps<{ walkIn?: boolean; date: string; time?: string; resource?: string; resources: { id: string; name: string }[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const service = ref<string | null>(null)
const contact = ref<string | null>(null)
const isNew = ref(!!props.walkIn && can('contacts.contact.create'))
const person = ref({ name: '', email: '', phone: '' })
const date = ref(props.date)
const time = ref(props.time ?? '')
const resource = ref(props.resource ?? '')
const session = ref('')
const people = ref('1')
const note = ref('')
const outsideHours = ref(false)

const { data: chosen } = useQuery({ queryKey: computed(() => ['record', 'bookings.service', service.value]), queryFn: () => get<One>(`/api/records/bookings.service/${service.value}`), enabled: computed(() => !!service.value) })
const kind = computed(() => (service.value ? (chosen.value?.record.values.kind as string | undefined) : undefined))
const { data: dates } = useQuery({ queryKey: computed(() => ['bookings', 'free', 'class', service.value]), queryFn: () => get<Free>(`/api/bookings/free?service=${service.value}&from=${props.date}`), enabled: computed(() => kind.value === 'CLASS') })
watch(service, () => { session.value = '' })

async function save() {
  const worked = await form.submit(async () => {
    const common = { serviceId: service.value, people: Number(people.value) || 1, outsideHours: outsideHours.value }
    if (props.walkIn) return post('/api/bookings/walk-in', { ...common, contactId: isNew.value ? null : contact.value, name: person.value.name, phone: person.value.phone, resourceId: resource.value || null, sessionId: session.value || null })
    if (isNew.value) {
      contact.value = (await post<{ id: string }>('/api/records/contacts.contact', { kind: 'PERSON', customer: true, name: person.value.name, email: person.value.email || null, phone: person.value.phone || null })).id
      isNew.value = false
    }
    await post('/api/records/bookings.booking', { ...common, contactId: contact.value, note: note.value || null, ...(kind.value === 'CLASS' ? { sessionId: session.value || null } : { date: date.value || null, time: time.value, resources: resource.value ? [{ resourceId: resource.value }] : [] }) })
  })
  if (!worked) return
  toast(props.walkIn ? 'Checked in' : 'Booked')
  await refresh()
  emit('close')
}
const other = computed(() => (form.problem.value && !Object.keys(form.fields.value).length ? form.problem.value : ''))
</script>

<template>
  <ModalDialog :title="walkIn ? 'Someone walked in' : 'New booking'" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Service" required :error="form.fields.value.serviceId"><LinkInput :id="x.id" v-model="service" link-to="bookings.service" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <template v-if="isNew">
        <TextField v-model="person.name" label="Name of the customer" required maxlength="200" autocomplete="off" :error="form.fields.value.name" />
        <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="person.phone" label="Phone" type="tel" maxlength="40" autocomplete="off" :error="form.fields.value.phone" /><TextField v-if="!walkIn" v-model="person.email" label="Email" type="email" maxlength="254" autocomplete="off" :error="form.fields.value.email" /></div>
      </template>
      <FormField v-else v-slot="x" label="Customer" required :error="form.fields.value.contactId"><LinkInput :id="x.id" v-model="contact" link-to="contacts.contact" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <button v-if="can('contacts.contact.create')" type="button" class="link -mt-2 block text-sm" @click="isNew = !isNew">{{ isNew ? 'Choose a known customer' : 'Add a new customer' }}</button>
      <FormField v-if="kind === 'CLASS'" v-slot="x" label="Class date" required :error="form.fields.value.sessionId">
        <select :id="x.id" v-model="session" class="input" :aria-invalid="x.invalid"><option value="">Choose a date</option><option v-for="s in dates?.sessions" :key="s.id" :value="s.id" :disabled="!s.left">{{ longDay(s.date) }}, {{ s.time }} ({{ s.left ? `${s.left} free` : 'full' }})</option></select>
      </FormField>
      <template v-else>
        <FormField v-slot="x" label="With or in" :error="form.fields.value.resources ?? form.fields.value['resources.0.resourceId']"><select :id="x.id" v-model="resource" class="input"><option value="">The first that is free</option><option v-for="r in resources" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
        <template v-if="!walkIn">
          <div class="grid grid-cols-2 gap-4"><TextField v-model="date" label="Date" type="date" required :error="form.fields.value.date" /><TextField v-model="time" label="Time" type="time" required :error="form.fields.value.time && !service ? form.fields.value.time : undefined" /></div>
          <FreeTimes v-if="service && kind" v-model="time" :service="service" :date="date" :resource="resource || null" />
          <WhyNot :service="service" :date="date" :time="time" :resource="resource || null" />
        </template>
      </template>
      <TextField v-if="kind && kind !== 'ONE'" v-model="people" label="People" inputmode="numeric" class="max-w-28" :error="form.fields.value.people" />
      <FormField v-if="!walkIn" v-slot="x" label="Note for us" :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-16" /></FormField>
      <label v-if="can('bookings.rules.override') && kind !== 'CLASS'" class="flex items-center gap-2.5 text-sm"><input v-model="outsideHours" type="checkbox" />Book it even outside working hours</label>
      <p v-if="form.fields.value.time && service" role="alert" class="text-sm text-bad">{{ form.fields.value.time }}</p>
      <p v-if="other" role="alert" class="text-sm text-bad">{{ other }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ walkIn ? 'Check in now' : 'Book' }}</UButton>
    </form>
  </ModalDialog>
</template>
