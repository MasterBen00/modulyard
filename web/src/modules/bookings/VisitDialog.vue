<script setup lang="ts">
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type VisitPlan, type VisitPlans } from './times'
import VisitTimes from './VisitTimes.vue'

/** Several services for one customer, one after the other. */
const props = defineProps<{ date: string; first: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const services = ref<(string | null)[]>([null, null])
const contact = ref<string | null>(null)
const day = ref(props.date)
const plan = ref<VisitPlan | null>(null)
const chosen = computed(() => [...new Set(services.value.filter((s): s is string => !!s))])
const load = (d: string) => get<VisitPlans>(`/api/bookings/visit-times?services=${chosen.value.join()}&date=${d}`)
async function save() {
  const worked = await form.submit(() => post('/api/bookings/visit', { contactId: contact.value, date: day.value, steps: plan.value!.steps.map((s) => ({ service: s.service, time: s.time })) }))
  if (!worked) return void refresh()
  toast('Booked')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Several services in one visit" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Customer" required :error="form.fields.value.contactId"><LinkInput :id="x.id" v-model="contact" link-to="contacts.contact" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-for="(_, i) in services" :key="i" v-slot="x" :label="`Service ${i + 1}`"><LinkInput :id="x.id" :model-value="services[i] ?? null" link-to="bookings.service" @update:model-value="services[i] = $event ?? null" /></FormField>
      <UButton v-if="services.length < 4" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="services.push(null)">Another service</UButton>
      <VisitTimes v-if="chosen.length > 1" v-model:day="day" v-model:plan="plan" :services="chosen" :first="first" :load="load" />
      <p v-else class="text-sm text-quiet">Choose at least two services. You then see the times at which they fit after each other, in the order with the least waiting.</p>
      <p v-if="form.problem.value && !form.fields.value.contactId" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!plan || !contact">Book all</UButton>
    </form>
  </ModalDialog>
</template>
