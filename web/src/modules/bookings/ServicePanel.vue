<script setup lang="ts">
import { computed, ref } from 'vue'
import { today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import FreeTimes from './FreeTimes.vue'
import WhyNot from './WhyNot.vue'

/** Answers "Why is 3 pm not available?" for this service. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const date = ref(today())
const time = ref('')
const isClass = computed(() => props.record.values.kind === 'CLASS')
const plan = computed(() => newWith('bookings.session', { serviceId: props.record.id }, { serviceId: props.record.values.name as string }))
</script>

<template>
  <section v-if="!record.archived && isClass" class="panel space-y-3 p-4 text-sm" aria-label="Class dates">
    <h2 class="font-semibold">Class dates</h2><p class="text-quiet">People book a place on a date that you plan.</p>
    <UButton v-if="can('bookings.session.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="plan">Plan a date</UButton>
  </section>
  <section v-else-if="!record.archived && can('bookings.booking.view')" class="panel space-y-3 p-4 text-sm" aria-label="Is it free?">
    <h2 class="font-semibold">Is it free?</h2>
    <div class="grid grid-cols-2 gap-3"><TextField v-model="date" label="Date" type="date" /><TextField v-model="time" label="Time" type="time" /></div>
    <FreeTimes v-model="time" :service="record.id" :date="date" />
    <WhyNot :service="record.id" :date="date" :time="time" />
  </section>
</template>
