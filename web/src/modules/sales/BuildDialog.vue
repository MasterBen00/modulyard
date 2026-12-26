<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { Rec } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Puts a product together, question by question. What does not go together cannot be chosen. */
interface Question { question: string; kind: 'CHOICE' | 'NUMBER'; optional: boolean; least: string | null; most: string | null; answer: string | null; problem: string | null; choices: { name: string; extra: string; blocked: string | null }[] }
interface View { name: string; about: string | null; questions: Question[]; parts: { text: string; amount: string }[]; price: string; text: string; with: string[]; ready: boolean }
const props = defineProps<{ type: string; record: Rec; builds: { id: string; name: string; about: string | null }[] }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
const form = useForm()
const build = ref(props.builds.length === 1 ? props.builds[0]!.id : '')
const answers = ref<Record<string, string>>({})
const quantity = ref('1')
const body = computed(() => ({ type: props.type, record: props.record.id, answers: answers.value, quantity: /^\d+(\.\d+)?$/.test(quantity.value.trim()) ? quantity.value.trim() : null, version: props.record.version }))
const { data, error } = useQuery({ queryKey: computed(() => ['sales-build', build.value, body.value]), queryFn: () => post<View>(`/api/sales/builds/${build.value}/try`, body.value), enabled: computed(() => !!build.value), placeholderData: keepPreviousData })
const pick = (q: Question, name: string) => { answers.value = { ...answers.value, [q.question]: answers.value[q.question] === name ? '' : name } }
async function use() {
  if (!(await form.submit(() => post(`/api/sales/builds/${build.value}/use`, body.value)))) return
  toast('Added')
  emit('close')
  await client.invalidateQueries()
}
</script>

<template>
  <ModalDialog title="Put a product together" wide @close="emit('close')">
    <form class="space-y-5 text-sm" novalidate @submit.prevent="use">
      <FormField v-if="builds.length > 1" v-slot="x" label="Product"><select :id="x.id" v-model="build" class="input" @change="answers = {}"><option value="">Choose</option><option v-for="b in builds" :key="b.id" :value="b.id">{{ b.name }}</option></select></FormField>
      <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
      <template v-if="build && data">
        <p v-if="data.about" class="text-quiet">{{ data.about }}</p>
        <fieldset v-for="q in data.questions" :key="q.question">
          <template v-if="q.kind === 'CHOICE'">
            <legend class="mb-2 font-medium">{{ q.question }}<span v-if="q.optional" class="font-normal text-quiet"> (optional)</span></legend>
            <div class="flex flex-wrap gap-2">
              <button v-for="c in q.choices" :key="c.name" type="button" class="min-h-10 rounded-xl border px-3.5 py-1.5 text-left" :class="[answers[q.question] === c.name ? 'border-brand ring-1 ring-brand' : 'border-line hover:bg-raised', c.blocked && 'opacity-50']" :aria-pressed="answers[q.question] === c.name" :disabled="!!c.blocked && answers[q.question] !== c.name" :title="c.blocked ?? undefined" @click="pick(q, c.name)">
                {{ c.name }}<span v-if="Number(c.extra)" class="ml-1.5 text-quiet">{{ Number(c.extra) > 0 ? '+' : '' }}{{ formatMoney(c.extra) }}</span><span v-if="c.blocked" class="block text-xs text-quiet">{{ c.blocked }}</span>
              </button>
            </div>
            <p v-if="q.problem" role="alert" class="mt-1 text-bad">{{ q.problem }}</p>
          </template>
          <TextField v-else :model-value="answers[q.question] ?? ''" :label="q.question + (q.optional ? ' (optional)' : '')" inputmode="decimal" class="max-w-60" :error="q.problem ?? undefined" @update:model-value="(v: string) => (answers = { ...answers, [q.question]: v })" />
        </fieldset>
        <div class="rounded-xl bg-raised p-4" aria-live="polite">
          <p v-for="p in data.parts" :key="p.text" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ p.text }}</span><span class="shrink-0 tabular-nums">{{ formatMoney(p.amount) }}</span></p>
          <p class="mt-2 flex justify-between gap-3 border-t border-line pt-2 text-base font-semibold"><span>Price of one</span><span class="tabular-nums">{{ formatMoney(data.price) }}</span></p>
          <p v-if="data.with.length" class="mt-1 text-quiet">Also taken from stock: {{ data.with.join(', ') }}</p>
        </div>
        <TextField v-model="quantity" label="How many" inputmode="decimal" class="max-w-32" :error="form.fields.value.quantity" />
        <p v-if="form.problem.value && !form.fields.value.quantity" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :disabled="!data.ready" :loading="form.busy.value">Add to the {{ type === 'sales.quote' ? 'quote' : 'order' }}</UButton>
      </template>
    </form>
  </ModalDialog>
</template>
