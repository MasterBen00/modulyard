<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import FreeTimes from './FreeTimes.vue'
import { useRefresh } from './times'
import WhyNot from './WhyNot.vue'

/** Another day, time, person or room. The keyboard's way to do what dragging does. */
export interface Moving { type: 'booking' | 'session'; id: string; version: number; title: string; service: string; minutes: number; date: string; time: string; resource: string; from: string; problem?: string }
const props = defineProps<{ moving: Moving; resources: { id: string; name: string }[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
form.problem.value = props.moving.problem ?? ''
const date = ref(props.moving.date)
const time = ref(props.moving.time)
const resource = ref(props.moving.resource)
const outsideHours = ref(false)
const isBooking = props.moving.type === 'booking'
async function save() {
  const worked = await form.submit(() => post(`/api/bookings/${props.moving.type}/${props.moving.id}/move`, { version: props.moving.version, date: date.value || null, time: time.value, fromResource: props.moving.from || null, toResource: resource.value === props.moving.from ? null : resource.value, outsideHours: outsideHours.value || null }))
  await refresh()
  if (!worked) return
  toast('Moved')
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Move ${moving.title}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-4"><TextField v-model="date" label="Date" type="date" /><TextField v-model="time" label="Time" type="time" /></div>
      <FormField v-if="moving.from" v-slot="x" label="With or in"><select :id="x.id" v-model="resource" class="input"><option v-for="r in resources" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
      <template v-if="isBooking">
        <FreeTimes v-model="time" :service="moving.service" :date="date" :minutes="moving.minutes" :resource="resource || null" :booking="moving.id" />
        <WhyNot :service="moving.service" :date="date" :time="time" :minutes="moving.minutes" :resource="resource || null" :booking="moving.id" />
      </template>
      <label v-if="can('bookings.rules.override')" class="flex items-center gap-2.5 text-sm"><input v-model="outsideHours" type="checkbox" />Move it even outside working hours</label>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ Object.values(form.fields.value)[0] ?? form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Move</UButton>
    </form>
  </ModalDialog>
</template>
