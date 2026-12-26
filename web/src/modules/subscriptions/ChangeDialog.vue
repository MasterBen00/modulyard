<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BillLines from './BillLines.vue'
import { API, useRefresh, type Preview } from './shared'

const props = defineProps<{ record: Rec }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const look = useForm()
const form = useForm()
const v = props.record.values
const plan = ref(v.planId as string | null)
const people = ref(String(v.people))
const addOns = ref(((v.addOns ?? []) as { planId: string; planIdLabel?: string; quantity: number }[]).map((a) => ({ planId: a.planId as string | null, label: a.planIdLabel ?? '', quantity: String(a.quantity) })))
const preview = ref<Preview | null>(null)
const whole = (text: string) => (/^\d{1,7}$/.test(text.trim()) ? Number(text) : 0)
const wanted = () => ({ planId: plan.value, people: whole(people.value), addOns: addOns.value.filter((a) => a.planId).map((a) => ({ planId: a.planId, quantity: whole(a.quantity) })) })
const start = JSON.stringify(wanted())
let timer = 0
let turn = 0
/** The amounts come from the server, worked out like the real bill. */
watch(() => JSON.stringify(wanted()), (now) => {
  clearTimeout(timer)
  preview.value = null
  const mine = ++turn
  if (now === start || !plan.value) return
  timer = window.setTimeout(async () => {
    let found: Preview | null = null
    await look.submit(async () => { found = await post<Preview>(`${API}/${props.record.id}/change/preview`, { change: wanted() }) })
    if (mine === turn) preview.value = found
  }, 350)
})
onBeforeUnmount(() => clearTimeout(timer))
async function save() {
  if (!(await form.submit(() => post(`${API}/${props.record.id}/change`, { version: props.record.version, change: wanted(), expected: preview.value?.bill?.total })))) return
  toast('Changed')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Change this subscription" wide @close="emit('close')">
    <form class="space-y-5" novalidate @submit.prevent="save">
      <div class="grid gap-4 sm:grid-cols-[minmax(0,1fr)_8rem]">
        <FormField v-slot="x" label="Plan" :error="look.fields.value.planId"><LinkInput :id="x.id" v-model="plan" link-to="subscriptions.plan" where="kind=PLAN" :label="record.labels.planId" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <TextField v-model="people" label="People" inputmode="numeric" :error="look.fields.value.people" />
      </div>
      <fieldset class="space-y-3">
        <legend class="mb-1.5 text-sm font-medium">Add-ons</legend>
        <div v-for="(a, i) in addOns" :key="i" class="flex items-start gap-2">
          <div class="min-w-0 flex-1"><LinkInput :id="`add-on-${i}`" v-model="a.planId" name="Add-on" link-to="subscriptions.plan" where="kind=ADD_ON" :label="a.label" :invalid="!!look.fields.value[`addOns.${i}.planId`]" /><p v-if="look.fields.value[`addOns.${i}.planId`]" class="mt-1 text-sm text-bad">{{ look.fields.value[`addOns.${i}.planId`] }}</p></div>
          <input v-model="a.quantity" class="input w-20 text-right tabular-nums" inputmode="numeric" aria-label="How many" />
          <UButton color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Take off this add-on" @click="addOns.splice(i, 1)" />
        </div>
        <UButton color="neutral" variant="outline" size="sm" icon="i-lucide-plus" @click="addOns.push({ planId: null, label: '', quantity: '1' })">Add-on</UButton>
      </fieldset>
      <section v-if="look.busy.value || preview" class="rounded-lg border border-line bg-raised/40 p-4" aria-label="What is billed now" aria-live="polite">
        <USkeleton v-if="!preview" class="h-16 w-full" aria-label="Loading" />
        <template v-else>
          <BillLines v-if="preview.bill" :bill="preview.bill" total="Billed now" />
          <p v-else class="text-sm">Nothing is billed now. The change counts when the next period starts.</p>
          <p class="mt-3 border-t border-line pt-3 text-sm text-quiet">Income each month: {{ formatMoney(preview.monthlyBefore) }} now, {{ formatMoney(preview.monthlyAfter) }} after this.</p>
        </template>
      </section>
      <p v-if="form.problem.value || (look.problem.value && !Object.keys(look.fields.value).length)" role="alert" class="text-sm text-bad">{{ form.problem.value || look.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!preview">Change now</UButton>
    </form>
  </ModalDialog>
</template>
