<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import SelectField from './SelectField.vue'
import { plural, type Window } from './kit'

interface Open { company: string; today: string; windows: Window[] }
const route = useRoute()
const from = ref('')
const path = computed(() => `/api/open/laundry/${route.params.company}/book/${route.params.key}`)
const { data, error, isFetching } = useQuery({ queryKey: computed(() => ['laundry-open-book', path.value, from.value]), queryFn: () => get<Open>(path.value + (from.value ? '?from=' + from.value : '')), retry: false, placeholderData: (old) => old })
const form = useForm()
const used = ref(false)
const v = reactive({ day: '', windowId: '', name: '', address: '', phone: '', email: '', weekly: false, requestId: crypto.randomUUID() })
const e = computed(() => form.fields.value)
const display = ref('')
const options = computed(() => (data.value?.windows ?? []).map((w) => ({
  value: `${w.day}/${w.id}`, label: `${formatDate(w.day)} · ${w.name} · ${w.starts}–${w.ends} · ${plural(w.free, 'place')}`,
})))
watch(display, (selected) => { const [day, key] = selected.split('/'); v.day = day ?? ''; v.windowId = key ?? '' })
watch(from, () => { display.value = '' })
async function book() {
  if (await form.submit(() => post(path.value, { ...v, day: v.day || null, windowId: v.windowId || null }))) used.value = true
}
</script>

<template>
  <main class="mx-auto max-w-lg space-y-4 px-4 py-8">
    <header><p v-if="data" class="break-words text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold">{{ used ? 'Collection booked' : 'Book a laundry collection' }}</h1></header>
    <p v-if="used" class="panel p-4 text-success" role="status">We will collect on {{ formatDate(v.day) }} in the window you chose.</p>
    <p v-else-if="error && !data" class="panel p-4 text-bad" role="alert">This booking link cannot be opened.</p>
    <form v-else-if="data" class="panel space-y-4 p-4" novalidate @submit.prevent="book">
      <TextField v-model="from" label="Show windows from" type="date" :min="data.today" :error="error?.message || e.day" />
      <p v-if="!options.length && !isFetching" class="text-sm text-quiet">No free windows this week. Choose a later day.</p>
      <SelectField v-model="display" label="Collection window" required placeholder="Choose a free window" :options="options" :error="e.windowId" />
      <TextField v-model="v.name" label="Your name" required maxlength="100" :error="e.name" />
      <FormField v-slot="f" label="Collection address" required :error="e.address"><textarea :id="f.id" v-model="v.address" class="input min-h-20 w-full" maxlength="600" :aria-describedby="f.describedby" :aria-invalid="f.invalid" /></FormField>
      <TextField v-model="v.phone" label="Phone" type="tel" required maxlength="40" :error="e.phone" />
      <TextField v-model="v.email" label="Email" type="email" maxlength="200" :error="e.email" />
      <label class="flex items-center gap-2 text-sm"><input v-model="v.weekly" type="checkbox"> Collect every week when the window is free</label>
      <p v-if="form.problem.value && !Object.keys(e).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="isFetching">Book collection</UButton>
    </form>
    <p v-else class="text-quiet" role="status">Loading collection times</p>
  </main>
</template>
