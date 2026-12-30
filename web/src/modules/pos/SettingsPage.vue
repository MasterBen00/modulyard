<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { typed } from './money'
import ReaderSettings from './ReaderSettings.vue'
import type { Cashier, Settings } from './types'

interface Setup { settings: Settings; giftItem: string | null; cashiers: Cashier[]; tills: number; methods: number }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['pos-settings'], queryFn: () => get<Setup>('/api/pos/settings') })
const values = ref<Settings>({ taxIncluded: true, maxDiscount: '0', returnsByManagers: true, weighPrefix: null, receiptNote: null, giftItemId: null, giftMonths: null, pointsPer: null, pointValue: null, pointMonths: null, tips: false, menu: 'OFF' })
watch(data, (d) => { if (d) values.value = { ...d.settings } }, { immediate: true })
const again = () => client.invalidateQueries({ queryKey: ['pos-settings'] })
const form = useForm()
async function save() {
  const v = values.value
  if (await form.submit(() => put('/api/pos/settings', { ...v, maxDiscount: typed(v.maxDiscount) ?? v.maxDiscount, weighPrefix: v.weighPrefix || null, receiptNote: v.receiptNote || null, giftMonths: Number(v.giftMonths) || null, pointMonths: Number(v.pointMonths) || null, pointsPer: v.pointsPer ? typed(v.pointsPer) ?? v.pointsPer : null, pointValue: v.pointValue ? typed(v.pointValue) ?? v.pointValue : null }))) toast('Saved')
  await again()
}
const making = ref(false)
async function usual() {
  making.value = true
  await attempt(() => post('/api/pos/settings/usual'), 'The usual set-up is there')
  await again()
  making.value = false
}
const who = ref<Cashier | null>(null)
const pin = ref('')
const pinForm = useForm()
async function setPin() {
  if (!(await pinForm.submit(() => put(`/api/pos/cashiers/${who.value!.id}/pin`, { pin: pin.value })))) return
  toast(`${who.value!.name} has a new PIN`)
  who.value = null
  await again()
}
const lists = [
  { to: '/r/pos.till', title: 'Tills', about: 'Each has its own drawer, receipt numbers and place the goods leave from.' },
  { to: '/r/pos.shop_rules', title: 'Rules of shops', about: 'Other prices, buttons, limits or ways to pay for some tills. Choose the rules in each till.' },
  { to: '/r/pos.method', title: 'Ways to pay', about: 'Cash, card readers and machines, mobile wallets, on account and store credit.' },
  { to: '/r/pos.coupon', title: 'Discount codes', about: 'A code takes some percent off the whole bill, for some days or some times.' },
  { to: '/r/pos.reason', title: 'Cash reasons', about: 'Why cash goes in or out, and the account behind it.' },
  { to: '/r/pos.table', title: 'Tables', about: 'For a restaurant. With at least one, the till shows the room and keeps orders open.' },
  { to: '/r/pos.station', title: 'Kitchen stations', about: 'Which categories go to which screen. Without stations, everything goes to one kitchen.' },
  { to: '/r/pos.favourite', title: 'Favourites', about: 'Items that get a button on the till.' },
]
</script>

<template>
  <PageHeader title="Till settings"><UButton v-if="data?.tills" to="/till" icon="i-lucide-scan-barcode">Open the till</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else class="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_24rem]">
    <div class="space-y-6">
      <section v-if="!data.tills || !data.methods" class="panel p-5">
        <h2 class="font-semibold">Start quickly</h2>
        <p class="mt-1 text-sm text-quiet">Makes one till, a manager, the usual ways to pay and the usual cash reasons. You can change all of it. Accounting has to be set up first.</p>
        <UButton class="mt-4" :loading="making" @click="usual">Make the usual set-up</UButton>
      </section>
      <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
        <h2 class="font-semibold">Selling</h2>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="values.taxIncluded" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Prices include tax</span><span class="block text-quiet">The customer pays the price they see. The tax is taken out of it.</span></span></label>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="values.returnsByManagers" type="checkbox" class="mt-0.5" /><span><span class="font-medium">A manager approves returns</span><span class="block text-quiet">The manager types their PIN at the till.</span></span></label>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="values.tips" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Ask for a tip</span><span class="block text-quiet">Tips are kept apart from sales, as money for the staff. Pay them out as cash out, "Tips to the staff".</span></span></label>
        <FormField v-slot="f" label="Menu on the guests' phones" help="Guests open it with the QR code on their table. What they ask for waits at the till until you take it." :error="form.fields.value.menu"><select :id="f.id" v-model="values.menu" class="input" :aria-describedby="f.describedby"><option value="OFF">Off</option><option value="READ">Only to read</option><option value="ORDER">To read and order</option></select></FormField>
        <p v-if="values.menu !== 'OFF'" class="flex flex-wrap gap-x-4 text-sm"><RouterLink class="link" to="/r/pos.menu_part">What is on the menu</RouterLink><RouterLink class="link" to="/pos/menu-cards">Print the codes</RouterLink></p>
        <FormField v-slot="f" label="Discount without a manager, up to %" :error="form.fields.value.maxDiscount"><input :id="f.id" v-model="values.maxDiscount" class="input max-w-32 text-right tabular-nums" inputmode="decimal" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        <FormField v-slot="f" label="Labels from the scale start with" help="Two digits, such as 21. Then five digits for the item's code and five for the grams. Leave it empty without such a scale." :error="form.fields.value.weighPrefix"><input :id="f.id" :value="values.weighPrefix ?? ''" class="input max-w-32" inputmode="numeric" maxlength="2" :aria-invalid="f.invalid" :aria-describedby="f.describedby" @input="values.weighPrefix = ($event.target as HTMLInputElement).value" /></FormField>
        <FormField v-slot="f" label="Text under every receipt" :error="form.fields.value.receiptNote"><textarea :id="f.id" :value="values.receiptNote ?? ''" class="input min-h-20" placeholder="Thank you. Returns within 14 days with this receipt." :aria-invalid="f.invalid" :aria-describedby="f.describedby" @input="values.receiptNote = ($event.target as HTMLTextAreaElement).value" /></FormField>
        <div class="space-y-4 border-t border-line pt-5">
          <div><h2 class="font-semibold">Gift cards</h2><p class="mt-1 text-sm text-quiet">Selling this item makes a card with a code of its own. The money counts as sales only when the card is used.</p></div>
          <FormField v-slot="f" label="Item that is the gift card" help="Make a service without a price and without tax for it. Empty: no gift cards are sold." :error="form.fields.value.giftItemId"><LinkInput :id="f.id" v-model="values.giftItemId" link-to="catalogue.item" :label="data.giftItem ?? undefined" /></FormField>
          <FormField v-slot="f" label="Valid for, months" help="Empty: for ever. Check what the law asks for in your country." :error="form.fields.value.giftMonths"><input :id="f.id" v-model="values.giftMonths" class="input max-w-32 text-right tabular-nums" inputmode="numeric" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        </div>
        <div class="space-y-4 border-t border-line pt-5">
          <div><h2 class="font-semibold">Points</h2><p class="mt-1 text-sm text-quiet">Known customers collect points and pay with them later. <RouterLink class="link" to="/r/pos.loyalty_level">Levels</RouterLink> give more points, and <RouterLink class="link" to="/r/pos.loyalty_reward">rewards</RouterLink> are things you give for points.</p></div>
          <div class="grid gap-4 sm:grid-cols-2">
            <FormField v-slot="f" label="One point for each" help="The amount somebody spends. Empty: nobody gets points." :error="form.fields.value.pointsPer"><input :id="f.id" v-model="values.pointsPer" class="input text-right tabular-nums" inputmode="decimal" placeholder="100" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
            <FormField v-slot="f" label="A point pays" help="What it is worth at the till." :error="form.fields.value.pointValue"><input :id="f.id" v-model="values.pointValue" class="input text-right tabular-nums" inputmode="decimal" placeholder="1" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
            <FormField v-slot="f" label="Points end after, months" help="Empty: never. The oldest are used first." :error="form.fields.value.pointMonths"><input :id="f.id" v-model="values.pointMonths" class="input text-right tabular-nums" inputmode="numeric" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
          </div>
        </div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </div>
    <div class="space-y-6">
      <section class="panel p-5">
        <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Cashiers</h2><RouterLink to="/r/pos.cashier" class="link text-sm">Change the list</RouterLink></div>
        <ul class="mt-2 divide-y divide-line text-sm">
          <li v-for="c in data.cashiers" :key="c.id" class="flex items-center justify-between gap-3 py-2.5">
            <span>{{ c.name }}<span class="block text-quiet">{{ [c.manager && 'Manager', !c.ready && 'has no PIN yet'].filter(Boolean).join(', ') || 'Cashier' }}</span></span>
            <UButton size="sm" color="neutral" variant="outline" :aria-label="`${c.ready ? 'New PIN' : 'Set a PIN'} for ${c.name}`" @click="who = c; pin = ''">{{ c.ready ? 'New PIN' : 'Set a PIN' }}</UButton>
          </li>
          <li v-if="!data.cashiers.length" class="py-2.5 text-quiet">Nobody yet.</li>
        </ul>
      </section>
      <ReaderSettings />
      <section class="panel p-5 text-sm"><h2 class="mb-2 font-semibold">Lists</h2><p v-for="l in lists" :key="l.to" class="py-1.5"><RouterLink :to="l.to" class="link">{{ l.title }}</RouterLink><span class="block text-quiet">{{ l.about }}</span></p></section>
    </div>
  </div>
  <ModalDialog v-if="who" :title="`PIN for ${who.name}`" @close="who = null">
    <form class="space-y-4" novalidate @submit.prevent="setPin">
      <TextField v-model="pin" label="PIN" type="password" inputmode="numeric" autocomplete="new-password" maxlength="8" autofocus help="4 to 8 digits. It is stored so that nobody can read it." :error="pinForm.problem.value" />
      <UButton type="submit" :loading="pinForm.busy.value" :disabled="pin.length < 4">Save</UButton>
    </form>
  </ModalDialog>
</template>
