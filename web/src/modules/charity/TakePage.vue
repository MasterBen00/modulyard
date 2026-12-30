<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { METHODS, many, newRow, sent, total, used, type Desk } from './kit'

/** Gifts from the post, the plate or the bank statement, all in one table. */
const client = useQueryClient()
const route = useRoute()
const { data: d, error } = useQuery({ queryKey: ['charity', 'desk'], queryFn: () => get<Desk>('/api/charity/desk'), refetchOnWindowFocus: false })
const first = () => ({ ...newRow(), to: String(route.query.for ?? ''), contactId: route.query.contact ? String(route.query.contact) : null })
const rows = ref([first()])
const v = ref({ date: today(), account: '', method: 'CASH' })
watch(d, (x) => { if (x && !v.value.account) v.value.account = x.accounts[0]?.id ?? '' }, { immediate: true })
const filled = computed(() => rows.value.filter(used))
const sum = computed(() => total(filled.value))
const form = useForm()
const saved = ref<{ count: number; total: string } | null>(null)
const more = () => { const last = rows.value.at(-1); rows.value.push({ ...newRow(), to: last?.to ?? '', kind: last?.kind ?? 'MONEY' }) }
const drop = (i: number) => { rows.value.splice(i, 1); if (!rows.value.length) rows.value.push(newRow()) }
async function save() {
  saved.value = null
  let got: { count: number; total: string } | null = null
  const x = v.value
  if (!(await form.submit(async () => { got = await post('/api/charity/gifts', { date: x.date || null, accountId: x.account || null, method: x.method, rows: filled.value.map(sent) }) }))) return
  saved.value = got
  rows.value = [newRow()]
  await Promise.all(['charity', 'list', 'side', 'record'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
</script>

<template>
  <PageHeader title="Write down gifts" note="All lines are saved together, or none of them." :back="{ to: '/charity/today', title: 'Charity today' }" />
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 rounded-xl" aria-label="Loading" />
  <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="save">
    <p v-if="saved" role="status" class="rounded-md bg-success/10 p-3">Saved {{ many(saved.count, 'gift') }}, {{ formatMoney(saved.total) }} together. <RouterLink to="/r/charity.gift" class="link">Look at them</RouterLink></p>
    <div class="panel grid grid-cols-1 gap-4 p-4 sm:grid-cols-3"><TextField v-model="v.date" type="date" label="Day" :error="form.fields.value.date" /><FormField v-slot="x" label="How" :error="form.fields.value.method"><select :id="x.id" v-model="v.method" class="input"><option v-for="(name, key) in METHODS" :key="key" :value="key">{{ name }}</option></select></FormField><FormField v-slot="x" label="Into" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in d.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField></div>
    <ol class="space-y-3"><li v-for="(r, i) in rows" :key="r.key" class="panel p-4" :aria-label="`Gift ${i + 1}`"><div class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-[2fr_1fr_2fr_auto]">
      <FormField v-slot="x" label="Who gave" help="Leave it empty when nobody knows."><LinkInput v-bind="x" v-model="r.contactId" link-to="contacts.contact" placeholder="Find a contact" /></FormField>
      <TextField v-model="r.amount" :label="r.kind === 'GOODS' ? 'Worth about' : 'Amount'" inputmode="decimal" :required="r.kind === 'MONEY'" :error="rows.length === 1 ? form.fields.value.amount : undefined" />
      <FormField v-slot="x" label="For" :error="rows.length === 1 ? (form.fields.value.fundId ?? form.fields.value.appealId ?? form.fields.value.grantId) : undefined"><select :id="x.id" v-model="r.to" class="input"><option value="">General purposes</option><optgroup v-if="d.appeals.length" label="Appeals"><option v-for="a in d.appeals" :key="a.id" :value="`appeal:${a.id}`">{{ a.name }}</option></optgroup><optgroup v-if="d.funds.length" label="Funds"><option v-for="a in d.funds" :key="a.id" :value="`fund:${a.id}`">{{ a.name }}</option></optgroup><optgroup v-if="d.grants.length" label="Grants"><option v-for="a in d.grants" :key="a.id" :value="`grant:${a.id}`">{{ a.name }}</option></optgroup></select></FormField>
      <UButton class="self-end" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Take gift ${i + 1} away`" @click="drop(i)" /></div>
      <div v-if="!r.contactId" class="mt-3 grid grid-cols-1 gap-4 sm:grid-cols-2 lg:max-w-2xl"><TextField v-model="r.name" label="Or a new name" maxlength="200" :error="rows.length === 1 ? form.fields.value.name : undefined" /><TextField v-model="r.email" label="Their email, for the receipt" type="email" maxlength="200" :error="rows.length === 1 ? form.fields.value.email : undefined" /></div>
      <div v-if="r.kind === 'GOODS'" class="mt-3 lg:max-w-2xl"><TextField v-model="r.what" label="What it is" required maxlength="300" :error="rows.length === 1 ? form.fields.value.what : undefined" /></div>
      <p class="mt-3 flex flex-wrap gap-x-5 gap-y-2"><label class="flex items-center gap-2"><input type="checkbox" :checked="r.kind === 'GOODS'" @change="r.kind = r.kind === 'GOODS' ? 'MONEY' : 'GOODS'">Things, not money</label><label v-if="r.kind === 'MONEY'" class="flex items-center gap-2"><input v-model="r.expected" type="checkbox">Promised, not here yet</label><label v-if="d.tax && r.kind === 'MONEY'" class="flex items-center gap-2"><input v-model="r.tax" type="checkbox">With the declaration for the tax office</label></p></li></ol>
    <div class="flex flex-wrap items-center justify-between gap-4"><UButton color="neutral" variant="outline" icon="i-lucide-plus" :disabled="rows.length >= 200" @click="more">One more gift</UButton><p class="flex flex-wrap items-center gap-4"><span class="text-base">{{ many(filled.length, 'gift') }}, <b class="tabular-nums">{{ formatMoney(sum) }}</b></span><UButton type="submit" size="lg" :loading="form.busy.value" :disabled="!filled.length">Save</UButton></p></div>
    <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.rows ?? form.problem.value }}</p>
  </form>
</template>
