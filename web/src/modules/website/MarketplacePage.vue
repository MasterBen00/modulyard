<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { toast } from '../../core/ui/toast'

interface Settings { open: boolean; percent: number | string; holdDays: number | string; account: string | null; unit: string | null; terms: string | null }
interface Seller { id: string; name: string; state: string; ready: string; coming: string; toSend: number; troubles: number }
const { data, error, refetch } = useQuery({ queryKey: ['website', 'market'], queryFn: () => get<{ settings: Settings; sell: string | null; sellers: Seller[] }>('/api/website/market') })
const form = reactive(useForm())
const s = ref<Settings>()
// Filled once, so a refetch never empties what somebody is typing.
watch(data, (d) => { if (d && !s.value) s.value = { ...d.settings, percent: String(d.settings.percent), holdDays: String(d.settings.holdDays), terms: d.settings.terms ?? '' } }, { immediate: true })
async function save() {
  const v = s.value!
  if (await form.submit(() => put('/api/website/market', { ...v, percent: v.percent === '' ? null : Number(v.percent), holdDays: v.holdDays === '' ? null : Number(v.holdDays) }))) { toast('Saved'); await refetch() }
}
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="Marketplace" note="Other businesses offer their goods in your store. Your customers buy from you and pay you. The seller sends the goods, and you pay them less your commission." />
    <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data || !s" class="h-60 rounded-xl" aria-label="Loading" />
    <template v-else>
      <section class="panel overflow-x-auto" aria-label="Sellers" tabindex="0">
        <p v-if="!data.sellers.length" class="p-5 text-sm">No sellers yet. <template v-if="data.sell">They can ask on <a :href="data.sell" target="_blank" rel="noopener" class="text-brand hover:underline">this page of your website</a>, or you add them under Sellers.</template><template v-else>Allow it below, or add one under Sellers.</template></p>
        <table v-else class="w-full text-sm">
          <thead><tr class="border-b border-line text-left text-quiet"><th class="p-3 font-medium">Seller</th><th class="p-3 text-right font-medium">Ready to pay out</th><th class="p-3 text-right font-medium">Later</th><th class="p-3 text-right font-medium">To send</th><th class="p-3 text-right font-medium">Troubles</th></tr></thead>
          <tbody class="divide-y divide-line">
            <tr v-for="r in data.sellers" :key="r.id">
              <td class="p-3"><RouterLink :to="`/r/website.seller/${r.id}`" class="font-medium text-brand hover:underline">{{ r.name }}</RouterLink><span v-if="r.state !== 'ACTIVE'" class="ml-2 text-quiet">{{ r.state === 'WAITING' ? 'Waiting for you' : 'Stopped' }}</span></td>
              <td class="p-3 text-right tabular-nums" :class="Number(r.ready) < 0 ? 'text-bad' : ''">{{ formatMoney(r.ready) }}</td><td class="p-3 text-right tabular-nums">{{ formatMoney(r.coming) }}</td><td class="p-3 text-right tabular-nums">{{ r.toSend }}</td><td class="p-3 text-right tabular-nums">{{ r.troubles }}</td>
            </tr>
          </tbody>
        </table>
      </section>
      <form v-if="can('website.settings.manage')" class="panel max-w-2xl space-y-4 p-5" novalidate aria-label="Rules for sellers" @submit.prevent="save">
        <h2 class="font-semibold">Rules for sellers</h2>
        <UCheckbox v-model="s.open" label="Businesses can ask to sell" :description="data.sell ? `On ${data.sell}` : 'On a page of your website.'" />
        <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="s.percent as string" label="Your commission, in percent" inputmode="decimal" :error="form.fields.percent" /><TextField v-model="s.holdDays as string" label="Pay out after how many days" inputmode="numeric" help="Counted from when it was sent, so a customer has time to say that something is wrong." :error="form.fields.holdDays" /></div>
        <FormField v-slot="x" label="Account for what sellers sold" :error="form.fields.account" help="The payout is a draft bill on this account, with your commission taken off."><LinkInput :id="x.id" v-model="s.account" link-to="accounting.account" where="kind=COST_OF_SALES" label="Account for what sellers sold" /></FormField>
        <FormField v-slot="x" label="Unit of what they offer" :error="form.fields.unit"><LinkInput :id="x.id" v-model="s.unit" link-to="catalogue.unit" label="Unit of what they offer" /></FormField>
        <FormField v-slot="x" label="Your terms for sellers" help="Shown where they ask to sell, and in their portal."><textarea :id="x.id" v-model="s.terms" class="input min-h-24" :aria-describedby="x.describedby" /></FormField>
        <p v-if="form.problem && !Object.keys(form.fields).length" role="alert" class="text-sm text-bad">{{ form.problem }}</p>
        <UButton type="submit" :loading="form.busy">Save</UButton>
      </form>
    </template>
  </div>
</template>
