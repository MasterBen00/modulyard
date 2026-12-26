<script setup lang="ts">
import { ref } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import DetailFields from './DetailFields.vue'
import type { VisitPlan, VisitPlans } from './times'
import VisitTimes from './VisitTimes.vue'

/** A customer books several services after each other. */
const props = defineProps<{ base: string; today: string; services: { id: string; name: string; minutes: number; price: string | null }[] }>()
const emit = defineEmits<{ back: []; done: [made: { number: string; when: string; email: string }] }>()
const form = useForm()
const chosen = ref<string[]>([])
const day = ref(props.today)
const plan = ref<VisitPlan | null>(null)
const fee = ref<string | null>(null)
const person = ref({ name: '', email: '', phone: '', website: '' })
const note = ref('')
const agreed = ref(false)
const load = async (d: string) => {
  const found = await get<VisitPlans>(`${props.base}/visit-times?services=${chosen.value.join()}&date=${d}`)
  fee.value = found.fee
  return found
}
async function book() {
  let made = { number: '', when: '', email: '' }
  if (await form.submit(async () => { made = await post(`${props.base}/visit`, { ...person.value, note: note.value, agreed: agreed.value, date: day.value, price: plan.value!.price, steps: plan.value!.steps.map((s) => ({ service: s.service, time: s.time })) }) })) emit('done', made)
}
</script>

<template>
  <section class="panel p-5 sm:p-6">
    <button type="button" class="mb-3 inline-flex min-h-8 items-center gap-1 text-sm text-quiet hover:text-ink" @click="emit('back')"><UIcon name="i-lucide-arrow-left" class="size-4" />All services</button>
    <h2 class="text-lg font-semibold">Several services in one visit</h2>
    <p class="mt-1 text-sm text-quiet">Choose 2 to 4. We find the order in which you wait least.</p>
    <form class="mt-4 space-y-5" novalidate @submit.prevent="book">
      <fieldset class="space-y-1"><legend class="sr-only">Services</legend>
        <label v-for="s in services" :key="s.id" class="flex items-center gap-3 rounded-lg border border-line px-4 py-3 text-sm has-checked:border-brand"><input v-model="chosen" type="checkbox" :value="s.id" :disabled="chosen.length > 3 && !chosen.includes(s.id)" class="size-4 accent-brand" /><span class="min-w-0 flex-1 break-words">{{ s.name }}</span><span class="shrink-0 text-quiet">{{ s.minutes }} min<template v-if="s.price">, {{ s.price }}</template></span></label>
      </fieldset>
      <VisitTimes v-if="chosen.length > 1" v-model:day="day" v-model:plan="plan" :services="chosen" :first="today" :load="load" />
      <template v-if="plan && chosen.length > 1">
        <DetailFields v-model="person" :fields="form.fields.value" />
        <FormField v-slot="x" label="Anything we should know?" :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="2000" /></FormField>
        <label v-if="fee" class="flex items-start gap-2.5 rounded-lg border border-line p-4 text-sm"><input v-model="agreed" type="checkbox" class="mt-0.5" /><span><span class="font-medium">I pay {{ fee }} if I do not come and do not cancel before.</span><span v-if="form.fields.value.agreed" role="alert" class="mt-1 block text-bad">{{ form.fields.value.agreed }}</span></span></label>
        <UButton type="submit" size="lg" :loading="form.busy.value">Book now</UButton>
      </template>
      <p v-if="form.problem.value && !form.fields.value.agreed" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    </form>
  </section>
</template>
