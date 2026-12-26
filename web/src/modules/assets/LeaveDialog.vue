<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh, type Worth } from './kit'

const props = defineProps<{ asset: string; name: string; worth: Worth }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const kind = ref('SOLD')
const date = ref(today())
const amount = ref('')
const paid = ref<'paid' | 'owes'>('paid')
const account = ref<string | null>(null)
const buyer = ref<string | null>(null)
const reason = ref('')
const sold = computed(() => kind.value === 'SOLD')
async function save() {
  let id = ''
  const ok = await form.submit(async () => {
    id = (await post<{ id: string }>(`/api/assets/${props.asset}/leave`, { kind: kind.value, date: orNull(date.value), amount: sold.value ? orNull(amount.value) : null, accountId: sold.value && paid.value === 'paid' ? account.value : null, buyerId: sold.value ? buyer.value : null, reason: orNull(reason.value) })).id
  })
  if (!ok) return
  toast('Done')
  await refresh()
  emit('close')
  await router.push(`/r/assets.disposal/${id}`)
}
</script>

<template>
  <ModalDialog :title="`${name} leaves`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">It is worth {{ formatMoney(worth.bookValue) }} in the books today. What it lost until the date is posted first, then the gain or loss. After that nobody can hand it over any more. You can undo it from the page that opens.</p>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="What happened" :error="form.fields.value.kind"><select :id="x.id" v-model="kind" class="input"><option value="SOLD">Sold</option><option value="SCRAPPED">Scrapped</option><option value="LOST">Lost or stolen</option><option value="GIVEN_AWAY">Given away</option></select></FormField>
        <TextField v-model="date" label="Date" type="date" :max="today()" :error="form.fields.value.date" />
      </div>
      <template v-if="sold">
        <TextField v-model="amount" label="Sold for, without tax" inputmode="decimal" :error="form.fields.value.amount" />
        <fieldset class="flex flex-wrap gap-x-6 gap-y-2 text-sm"><legend class="mb-1.5 font-medium">The money</legend><label class="flex items-center gap-2"><input v-model="paid" type="radio" value="paid" name="paid" class="size-4 accent-brand" />Was paid</label><label class="flex items-center gap-2"><input v-model="paid" type="radio" value="owes" name="paid" class="size-4 accent-brand" />The buyer still owes it</label></fieldset>
        <FormField v-if="paid === 'paid'" v-slot="x" label="Money went to" :error="form.fields.value.accountId" help="If you made an invoice, choose the income account of its line."><LinkInput :id="x.id" v-model="account" link-to="accounting.account" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Buyer" :error="form.fields.value.buyerId"><LinkInput :id="x.id" v-model="buyer" link-to="contacts.contact" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      </template>
      <FormField v-slot="x" label="Reason or note" :error="form.fields.value.reason"><textarea :id="x.id" v-model="reason" class="input min-h-16" /></FormField>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ sold ? 'Sell' : 'Take out of the register' }}</UButton>
    </form>
  </ModalDialog>
</template>
