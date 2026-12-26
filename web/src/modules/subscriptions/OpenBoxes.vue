<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import type { BoxView } from './shared'

/** For the customer: when the next box comes, with a day that suits. */
const props = defineProps<{ base: string; date: (value: string | null) => string; number: (value: string, decimals?: number, most?: number) => string }>()
const client = useQueryClient()
const key = computed(() => ['open', props.base, 'boxes'])
const { data } = useQuery({ queryKey: key, queryFn: () => get<BoxView | null>(`${props.base}/boxes`), retry: false })
const form = useForm()
const asking = ref<'' | 'move' | 'address'>('')
const to = ref('')
const sendTo = ref('')
const told = ref('')
function ask(what: 'move' | 'address') {
  form.problem.value = told.value = ''
  form.fields.value = {}
  to.value = data.value?.nextOn ?? ''
  sendTo.value = data.value?.sendTo ?? ''
  asking.value = asking.value === what ? '' : what
}
async function send(path: string, body: object, text: string) {
  told.value = ''
  let now: BoxView | null = null
  if (!(await form.submit(async () => { now = await post<BoxView>(`${props.base}/boxes/${path}`, body) }))) return
  client.setQueryData(key.value, now)
  asking.value = ''
  told.value = text
}
const last = computed(() => data.value?.boxes.find((b) => b.state === 'SENT'))
</script>

<template>
  <section v-if="data?.goods.length" class="panel p-5 sm:p-6" aria-label="Your boxes">
    <h2 class="font-semibold">Your boxes</h2>
    <p v-if="data.nextOn && !data.waits" class="mt-1">The next one goes out on <strong>{{ date(data.nextOn) }}</strong>.</p>
    <p v-else class="mt-1">{{ data.waits ?? 'The first one is planned soon.' }}</p>
    <ul class="mt-3 list-disc pl-5 text-sm"><li v-for="g in data.goods" :key="g.item" class="break-words">{{ number(g.quantity, 0, 3) }} {{ g.unit }} {{ g.name }}</li></ul>
    <p v-if="data.sendTo" class="mt-3 text-sm whitespace-pre-line break-words">To: {{ data.sendTo }}</p>
    <p v-if="last" class="mt-3 text-sm text-quiet">The last one went out on {{ date(last.sentOn) }}.</p>
    <p v-if="told" role="status" class="mt-3 text-sm text-success">{{ told }}</p>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
    <template v-if="data.canRun">
      <div class="mt-4 flex flex-wrap gap-2">
        <template v-if="data.nextOn && !data.waits"><UButton color="neutral" variant="outline" :loading="form.busy.value && !asking" @click="send('skip', { on: data.nextOn }, 'Skipped. Your price stays the same.')">Skip this one</UButton><UButton color="neutral" variant="outline" :aria-expanded="asking === 'move'" @click="ask('move')">Another day</UButton></template>
        <UButton color="neutral" variant="ghost" :aria-expanded="asking === 'address'" @click="ask('address')">Another address</UButton>
      </div>
      <p v-if="data.nextOn && !data.waits" class="mt-2 text-sm text-quiet">When you skip, the next one goes out on {{ date(data.following) }}. You still pay for your subscription.</p>
      <form v-if="asking === 'move'" class="mt-4 flex flex-wrap items-end gap-3" novalidate @submit.prevent="send('move', { to: to || null }, 'Your next box has another day.')"><TextField v-model="to" label="Next box on" type="date" :min="data.earliest ?? undefined" :error="form.fields.value.to" help="Later boxes move along." /><UButton type="submit" :loading="form.busy.value">Save</UButton></form>
      <form v-if="asking === 'address'" class="mt-4 space-y-3" novalidate @submit.prevent="send('address', { sendTo }, 'We send your boxes there from now on. One that is ready already keeps its address.')">
        <FormField v-slot="x" label="Send my boxes to" help="Empty for your usual address." :error="form.fields.value.sendTo"><textarea :id="x.id" v-model="sendTo" class="input" rows="4" maxlength="500" autocomplete="street-address" /></FormField>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </template>
  </section>
</template>
