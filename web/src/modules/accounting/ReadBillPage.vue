<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { can, company } from '../../core/session'
import LinkInput from '../../core/records/LinkInput.vue'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** A supplier's bill from a PDF or a photo, beside what was read from it. It becomes a draft; nothing is posted here. */
interface Choice { id: string; name: string }
interface Line { description: string; quantity: string; price: string; taxPercent: string | null; taxGroupId: string | null; taxGroup: string | null }
interface Found { supplier: Choice | null; supplierName: string | null; taxNumber: string | null; email: string | null; reference: string | null; date: string | null; dueOn: string | null; currency: string | null; taxIncluded: boolean; account: Choice | null; lines: Line[]; total: string | null; off: string | null }
const api = '/api/accounting/bill-reader'
const router = useRouter()
const ready = useQuery({ queryKey: ['bill-reader'], queryFn: () => get<{ ready: boolean }>(api) })
const reading = reactive(useForm())
const { busy, problem, fields, submit } = useForm()
const file = ref<File>()
let made = ''
const shown = ref('')
const found = ref<Found>()
const supplier = ref<Choice | null>(null)
const account = ref<Choice | null>(null)
const picture = computed(() => file.value?.type.startsWith('image/'))
const forget = () => { if (shown.value) URL.revokeObjectURL(shown.value) }
onBeforeUnmount(forget)
async function read(event: Event) {
  const box = event.target as HTMLInputElement
  const chosen = box.files?.[0]
  box.value = ''
  if (!chosen) return
  forget()
  file.value = chosen
  made = ''
  shown.value = URL.createObjectURL(chosen)
  found.value = undefined
  const form = new FormData()
  form.append('file', chosen)
  await reading.submit(async () => {
    const f = await post<Found>(api, form)
    supplier.value = f.supplier
    account.value = f.account
    found.value = f
  })
}
const addSupplier = () => submit(async () => {
  const f = found.value!
  const { id } = await post<{ id: string }>('/api/records/contacts.contact', { kind: 'ORGANISATION', name: f.supplierName, supplier: true, taxNumber: f.taxNumber, email: f.email })
  supplier.value = { id, name: f.supplierName! }
  toast('Supplier added')
})
async function save() {
  const f = found.value!
  const done = await submit(async () => {
    // When only the file failed, the draft is there already.
    if (!made) made = (await post<{ id: string }>('/api/records/accounting.bill', {
      contactId: supplier.value?.id ?? null, reference: f.reference || null, date: f.date || null, dueOn: f.dueOn || null, currency: f.currency, taxIncluded: f.taxIncluded,
      lines: f.lines.map((l) => ({ description: l.description, quantity: l.quantity, [f.currency ? 'foreignPrice' : 'price']: l.price, taxGroupId: l.taxGroupId, accountId: account.value?.id ?? null })),
    })).id
    const form = new FormData()
    form.append('file', file.value!)
    await post(`/api/files/of/accounting.bill/${made}`, form)
  })
  if (done) await router.push(`/r/accounting.bill/${made}`)
}
const input = 'w-full rounded-lg border border-line bg-panel px-3 py-2'
</script>

<template>
  <div>
    <PageHeader title="Read a bill" note="Choose a supplier's bill as a PDF or a photo. You check what was read, then it becomes a draft." />
    <div v-if="ready.data.value && !ready.data.value.ready" class="max-w-xl rounded-xl border border-line bg-panel p-4 text-sm">Reading bills needs an AI connection of your own. An owner can add one under <RouterLink to="/settings/connections" class="text-brand hover:underline">Connections</RouterLink>.</div>
    <template v-else>
      <div class="flex flex-wrap items-center gap-3 text-sm"><FileButton :label="file ? 'Another bill' : 'Choose a bill'" accept="application/pdf,image/png,image/jpeg" main :busy="reading.busy" @change="read" /><span class="text-quiet">Its words are sent to your AI connection. The file itself is not.</span></div>
      <p v-if="reading.busy" role="status" class="mt-4 text-sm text-quiet">Reading the bill. This can take a minute.</p>
      <p v-if="reading.problem" role="alert" class="mt-4 text-sm text-bad">{{ reading.problem }}</p>
      <div v-if="found" class="mt-5 grid gap-5 lg:grid-cols-2">
        <form class="space-y-4 rounded-xl border border-line bg-panel p-4 text-sm" novalidate aria-label="What was read" @submit.prevent="save">
          <p v-if="found.off" role="status" class="rounded-lg border border-warning/40 bg-warning/10 px-3 py-2">The lines come to {{ found.off.startsWith('-') ? `${found.off.slice(1)} less` : `${found.off} more` }} than the total on the paper, {{ found.total }}. Look for a line that was missed or read wrongly.</p>
          <FormField v-slot="x" label="Supplier" :error="fields.contactId"><LinkInput v-bind="x" link-to="contacts.contact" where="supplier=true" name="Supplier" :model-value="supplier?.id ?? null" :label="supplier?.name" @update:model-value="(id) => { if (!id) supplier = null }" @picked="(o) => (supplier = o && { id: o.id, name: o.label })" /></FormField>
          <p v-if="!supplier && found.supplierName" class="-mt-2 flex flex-wrap items-center gap-2 text-quiet">The paper says “{{ found.supplierName }}”.<UButton v-if="can('contacts.contact.create')" size="xs" color="neutral" variant="outline" :loading="busy" @click="addSupplier">Add this supplier</UButton></p>
          <div class="grid gap-4 sm:grid-cols-3">
            <FormField v-slot="x" label="Supplier's number" :error="fields.reference"><input v-bind="x" v-model="found.reference" :class="input" /></FormField>
            <FormField v-slot="x" label="Date" :error="fields.date"><input v-bind="x" v-model="found.date" type="date" :class="input" /></FormField>
            <FormField v-slot="x" label="Due" :error="fields.dueOn"><input v-bind="x" v-model="found.dueOn" type="date" :class="input" /></FormField>
          </div>
          <FormField v-slot="x" label="Account for these lines"><LinkInput v-bind="x" link-to="accounting.account" name="Account for these lines" :model-value="account?.id ?? null" :label="account?.name" @update:model-value="(id) => { if (!id) account = null }" @picked="(o) => (account = o && { id: o.id, name: o.label })" /></FormField>
          <ul aria-label="Lines" class="divide-y divide-line rounded-lg border border-line">
            <li v-for="(l, i) in found.lines" :key="i" class="flex flex-wrap items-end gap-2 px-3 py-2.5">
              <input v-model="l.description" :aria-label="`Description of line ${i + 1}`" :class="input" class="min-w-0 basis-full" />
              <label class="w-20"><span class="text-quiet">Quantity</span><input v-model="l.quantity" inputmode="decimal" :aria-label="`Quantity of line ${i + 1}`" :class="input" /></label>
              <label class="w-32"><span class="text-quiet">Price, {{ found.currency ?? company?.currencyCode }}</span><input v-model="l.price" inputmode="decimal" :aria-label="`Price of line ${i + 1}`" :class="input" /></label>
              <span class="flex-1 pb-2">{{ l.taxGroup ?? (l.taxPercent ? `Tax ${l.taxPercent}%: choose it in the draft` : 'No tax found') }}</span>
              <UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove line ${i + 1}`" @click="found.lines.splice(i, 1)" />
            </li>
          </ul>
          <p v-if="found.taxIncluded" class="text-quiet">The prices include tax.</p>
          <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
          <UButton type="submit" icon="i-lucide-file-check" :loading="busy" :disabled="!found.lines.length">Make a draft bill</UButton>
        </form>
        <div class="min-w-0"><img v-if="picture" :src="shown" alt="The bill" class="w-full rounded-xl border border-line" /><iframe v-else :src="shown" title="The bill" class="h-[75vh] w-full rounded-xl border border-line bg-white" /></div>
      </div>
    </template>
  </div>
</template>
