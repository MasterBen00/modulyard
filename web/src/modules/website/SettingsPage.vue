<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import NamedLink from '../../core/records/NamedLink.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import DesignPick from './DesignPick.vue'
import type { Looks } from './designs'
import LinksInput, { type Link } from './LinksInput.vue'
import PicturePick from './PicturePick.vue'

interface Site {
  address: string; online: boolean; shop: boolean; name: string; tagline: string; description: string; color: string; font: string; corners: string; look: string; logo: string | null; header: Link[]; footer: Link[]; footerText: string
  email: string; phone: string; place: string; hours: string; taxIncluded: boolean; warehouse: string | null; payCash: boolean; payBank: boolean; payTest: boolean; payCard: boolean; bankText: string; account: string | null; cash: string | null
  holdHours: number; returnDays: number; invoices: boolean; termsLink: string; changes: number; remind: boolean; trade: string; api: boolean; apiSites: string[]; design: string; feed: boolean; looks: Looks
}
interface View { site: Site; url: string | null; saved: boolean; stock: boolean; pages: boolean; ways: boolean; lists: string[]; leftOut: number }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['website-settings'], queryFn: () => get<View>('/api/website/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref<Site>()
const numbers = ref({ holdHours: '', returnDays: '' })
const words = ['tagline', 'description', 'footerText', 'email', 'phone', 'place', 'hours', 'bankText', 'termsLink'] as const
watch(data, (d) => {
  if (!d) return
  const site = JSON.parse(JSON.stringify(d.site)) as Site
  for (const w of words) site[w] ??= ''
  v.value = site
  numbers.value = { holdHours: String(site.holdHours), returnDays: String(site.returnDays) }
}, { immediate: true })
const whole = (text: string) => (/^\d{1,5}$/.test(text.trim()) ? Number(text) : -1)
async function save() {
  if (!(await form.submit(() => put('/api/website/settings', { ...v.value, holdHours: whole(numbers.value.holdHours), returnDays: whole(numbers.value.returnDays) })))) {
    toast('Look at the marked fields', true)
    return
  }
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['website-settings'] })
}
const starting = ref(false)
async function start() {
  starting.value = true
  if (await attempt(() => post('/api/website/start'), 'Three pages are ready for you to change')) await Promise.all([client.invalidateQueries({ queryKey: ['website-settings'] }), client.invalidateQueries({ queryKey: ['list'] })])
  starting.value = false
}
const f = computed(() => form.fields.value)
const copy = (text: string) => attempt(() => navigator.clipboard.writeText(text), 'Copied')
const site = computed(() => v.value!)
const prefix = `${location.origin}/s/`
</script>

<template>
  <PageHeader title="Website settings"><UButton v-if="data?.saved && data.site.online" :to="data.url!" target="_blank" color="neutral" variant="outline" icon="i-lucide-external-link">Open the website</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data || !v" class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
  <form v-else class="max-w-2xl space-y-6" novalidate @submit.prevent="save">
    <section v-if="data.saved && !data.pages" class="panel space-y-3 p-5 text-sm sm:p-6" aria-label="First pages">
      <h2 class="text-base font-semibold">Start with ready pages</h2>
      <p class="text-quiet">You get a first page, a page about you and a contact page with a form. Nobody sees them until you publish them.</p>
      <UButton :loading="starting" icon="i-lucide-wand-sparkles" @click="start">Make a first version</UButton>
    </section>

    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Website">
      <h2 class="font-semibold">Website</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="site.online" type="checkbox" class="mt-0.5" /><span><span class="font-medium">The website is open</span><span class="block text-quiet">Everybody with the address can see your published pages.</span></span></label>
      <TextField v-model="site.name" label="Name" required maxlength="120" :error="f.name" />
      <TextField v-model="site.address" label="Address" required maxlength="40" :error="f.address" :help="`${prefix}${site.address}`" />
      <div v-if="data.url && data.site.online" class="flex flex-wrap gap-2"><input class="input min-w-0 flex-1 basis-56" readonly :value="data.url" aria-label="Full address of the website" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy(data.url)">Copy</UButton></div>
      <TextField v-model="site.tagline" label="One line about you" maxlength="200" />
      <FormField v-slot="x" label="Text for search engines" help="Shown under your name in search results."><textarea :id="x.id" v-model="site.description" class="input min-h-16" maxlength="320" :aria-describedby="x.describedby" /></FormField>
    </section>

    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Look">
      <h2 class="font-semibold">Look</h2>
      <DesignPick v-model="site" :fields="f" />
      <div><p class="mb-1.5 text-sm font-medium">Logo</p><PicturePick v-model="site.logo" label="Choose a logo" :error="f.logo" /></div>
      <LinksInput v-model="site.header" title="Menu" field="header" :fields="f" />
      <LinksInput v-model="site.footer" title="Links at the bottom" field="footer" :fields="f" />
      <FormField v-slot="x" label="Text at the bottom"><textarea :id="x.id" v-model="site.footerText" class="input min-h-16" maxlength="1000" /></FormField>
    </section>

    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Contact">
      <h2 class="font-semibold">Contact</h2>
      <div class="grid gap-5 sm:grid-cols-2"><TextField v-model="site.email" label="Email" type="email" maxlength="200" :error="f.email" help="New orders and messages are sent here too." /><TextField v-model="site.phone" label="Phone" type="tel" maxlength="60" /></div>
      <div class="grid gap-5 sm:grid-cols-2">
        <FormField v-slot="x" label="Address of your shop or office"><textarea :id="x.id" v-model="site.place" class="input min-h-20" maxlength="500" /></FormField>
        <FormField v-slot="x" label="Opening hours"><textarea :id="x.id" v-model="site.hours" class="input min-h-20" maxlength="500" /></FormField>
      </div>
    </section>

    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Store">
      <h2 class="font-semibold">Store</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="site.shop" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Customers can order online</span><span class="block text-quiet">The website gets a shop, a basket and a checkout.</span></span></label>
      <template v-if="site.shop">
        <UAlert v-if="!data.ways" color="warning" variant="subtle" icon="i-lucide-truck" title="There is no way of delivery yet" description="Without one, the checkout does not ask how the goods get to the customer, and adds no charge."><template #actions><UButton to="/r/website.delivery_way" size="sm" color="neutral" variant="outline">Ways of delivery</UButton></template></UAlert>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="site.taxIncluded" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Prices include tax</span><span class="block text-quiet">If not, the tax is added at the checkout.</span></span></label>
        <fieldset class="space-y-3 text-sm">
          <legend class="mb-1.5 font-medium">Ways to pay</legend>
          <label class="flex items-start gap-2.5"><input v-model="site.payCash" type="checkbox" class="mt-0.5" /><span>Cash, on delivery or when they collect it</span></label>
          <label class="flex items-start gap-2.5"><input v-model="site.payCard" type="checkbox" class="mt-0.5" /><span>Card and other online payments<span class="block text-quiet">Customers pay on the page of your payment service. It appears in the checkout once that service is connected under Connections.</span></span></label>
          <label class="flex items-start gap-2.5"><input v-model="site.payBank" type="checkbox" class="mt-0.5" /><span>Bank transfer<span class="block text-quiet">The order waits until you say that the money is here.</span></span></label>
          <label class="flex items-start gap-2.5"><input v-model="site.payTest" type="checkbox" class="mt-0.5" /><span>Test payment</span></label>
          <p v-if="f.payCash" class="text-bad">{{ f.payCash }}</p>
        </fieldset>
        <UAlert v-if="site.payTest" color="warning" variant="subtle" icon="i-lucide-triangle-alert" title="Anybody can order without paying" description="A test payment moves no money, but the order counts as paid in your books. Turn it off before you sell for real." />
        <FormField v-if="site.payCash" v-slot="x" label="Account for cash" required :error="f.cash"><NamedLink :id="x.id" v-model="site.cash" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <template v-if="site.payBank || site.payTest">
          <FormField v-slot="x" label="Account for bank and test payments" required :error="f.account"><NamedLink :id="x.id" v-model="site.account" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        </template>
        <template v-if="site.payBank">
          <FormField v-slot="x" label="Where customers send the money" required :error="f.bankText"><textarea :id="x.id" v-model="site.bankText" class="input min-h-20" maxlength="2000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <TextField v-model="numbers.holdHours" label="Keep an unpaid order for, in hours" inputmode="numeric" class="max-w-24" :error="f.holdHours" help="After that the order ends by itself and the goods are free again." />
        </template>
        <FormField v-slot="x" label="Who can buy" :error="f.trade" help="Businesses ask for access at /trade on your website. You let them buy under Business customers."><select :id="x.id" v-model="site.trade" class="input" :aria-describedby="x.describedby"><option value="NO">Everybody</option><option value="ALSO">Everybody, and business customers with their own prices</option><option value="ONLY">Only business customers. Others see no prices</option></select></FormField>
        <FormField v-if="data.stock" v-slot="x" label="Sell from this warehouse" help="Empty means all of them together."><NamedLink :id="x.id" v-model="site.warehouse" link-to="inventory.warehouse" :describedby="x.describedby" /></FormField>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="site.invoices" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Make the invoice when an order is sent</span><span class="block text-quiet">Customers can download it from their order.</span></span></label>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="site.remind" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Offer a reminder for a basket left behind</span><span class="block text-quiet">Customers tick a box at the checkout. Only then we send one email, the morning after.</span></span></label>
        <TextField v-model="numbers.returnDays" label="Customers can ask to send something back for, in days" inputmode="numeric" class="max-w-24" :error="f.returnDays" help="Enter 0 to turn this off." />
        <TextField v-model="site.termsLink" label="Address of your terms" placeholder="/terms" :error="f.termsLink" help="Customers must accept them before they order. Leave it empty to ask nothing." />
      </template>
    </section>

    <section v-if="site.shop" class="panel space-y-5 p-5 sm:p-6" aria-label="Google, Facebook and Instagram">
      <h2 class="font-semibold">Google, Facebook and Instagram</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="site.feed" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Give out a list of all products</span><span class="block text-quiet">You add its address in your own Google Merchant Center or Facebook catalogue. They read it again every day, so prices and stock stay right.</span></span></label>
      <p v-if="site.feed && site.trade === 'ONLY'" class="text-sm text-quiet">There is no list while only business customers can buy, as nobody else may see your prices.</p>
      <p v-else-if="site.feed && !data.lists.length" class="text-sm text-quiet">Save to see the address.</p>
      <template v-else-if="site.feed">
        <div v-for="(list, i) in data.lists" :key="list" class="flex flex-wrap gap-2"><input class="input min-w-0 flex-1 basis-56" readonly :value="list" :aria-label="data.lists.length > 1 ? `Address of product list ${i + 1}` : 'Address of the product list'" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy(list)">Copy</UButton></div>
        <p v-if="data.leftOut" class="text-sm text-quiet">{{ data.leftOut }} {{ data.leftOut === 1 ? 'product is' : 'products are' }} left out, without a picture or a price.</p>
        <p v-if="!data.site.online" class="text-sm text-quiet">The website is not open, so nobody can read the list yet.</p>
      </template>
    </section>

    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Your own design or app">
      <h2 class="font-semibold">Your own design or app</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="site.api" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Give out pages, products and orders as data</span><span class="block text-quiet">A developer can then build another website or a phone app on it. It shows only what your website shows.</span></span></label>
      <FormField v-if="site.api" v-slot="x" label="Websites and apps that may use it" :error="f.apiSites" help="One on each line, such as https://shop.example.com, or myapp:// for a phone app. Sign-in links lead only to these."><textarea :id="x.id" :value="site.apiSites.join('\n')" class="input min-h-20 font-mono" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @input="site.apiSites = ($event.target as HTMLTextAreaElement).value.split('\n')" /></FormField>
      <p v-if="site.api" class="text-sm text-quiet">The address starts with <code>{{ data.url }}/api</code></p>
    </section>
    <p v-if="form.problem.value && !Object.keys(f).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
