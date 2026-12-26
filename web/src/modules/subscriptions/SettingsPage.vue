<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import IncomeSetting from './IncomeSetting.vue'
import { API } from './shared'

interface Values { taxIncluded: boolean; noticeDays: number; retryDays: number[]; endDays: number; whenUnpaid: 'PAUSE' | 'END' | 'NOTHING'; paymentAccountId: string | null; customerChange: boolean; customerPause: boolean; emailNote: string | null; stayCouponId: string | null; stayText: string | null; signUp: boolean }
const client = useQueryClient()
const origin = location.origin
const { data, error } = useQuery({ queryKey: ['subscriptions', 'settings'], queryFn: () => get<{ values: Values; accounts: { id: string; name: string }[]; coupons: { id: string; name: string }[]; paymentService: boolean }>(`${API}/settings`), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ taxIncluded: false, whenUnpaid: 'PAUSE', paymentAccountId: '', customerChange: true, customerPause: true, emailNote: '', stayCouponId: '', stayText: '', signUp: false })
const text = ref({ noticeDays: '', retryDays: '', endDays: '' })
watch(data, (d) => {
  if (!d) return
  const { noticeDays, retryDays, endDays, ...rest } = d.values
  v.value = { ...rest, paymentAccountId: rest.paymentAccountId ?? '', emailNote: rest.emailNote ?? '', stayCouponId: rest.stayCouponId ?? '', stayText: rest.stayText ?? '', signUp: !!rest.signUp }
  text.value = { noticeDays: String(noticeDays), retryDays: retryDays.join(', '), endDays: String(endDays) }
}, { immediate: true })
const whole = (t: string) => (/^\d{1,4}$/.test(t.trim()) ? Number(t) : -1)
async function save() {
  const values = { ...v.value, paymentAccountId: v.value.paymentAccountId || null, stayCouponId: v.value.stayCouponId || null, noticeDays: whole(text.value.noticeDays), endDays: whole(text.value.endDays), retryDays: text.value.retryDays.trim() ? text.value.retryDays.split(',').map(whole) : [] }
  if (!(await form.submit(() => put(`${API}/settings`, values)))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['subscriptions'] })
}
</script>

<template>
  <PageHeader title="Subscription settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="max-w-2xl space-y-6" novalidate @submit.prevent="save">
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Late payments">
      <div><h2 class="font-semibold">Late payments</h2><p class="mt-1 text-sm text-quiet">{{ data.paymentService ? 'Your payment service collects from customers who have a reference there. Everyone else gets reminders by email.' : 'Customers get reminders by email. To collect payments automatically, connect a payment service under Connections.' }}</p></div>
      <TextField v-model="text.retryDays" label="Try again or remind, days after the invoice is due" help="Such as 3, 7, 12. Leave it empty to do nothing." class="max-w-48" :error="form.fields.value.retryDays" />
      <div class="grid gap-5 sm:grid-cols-2">
        <TextField v-model="text.endDays" label="Last day, after it is due" inputmode="numeric" :error="form.fields.value.endDays" />
        <FormField v-slot="x" label="If it is still not paid then" :error="form.fields.value.whenUnpaid"><select :id="x.id" v-model="v.whenUnpaid" class="input"><option value="PAUSE">Pause the subscription</option><option value="END">End the subscription</option><option value="NOTHING">Do nothing</option></select></FormField>
      </div>
      <FormField v-slot="x" label="Collected money goes to" help="Without an account here, nothing is collected automatically." :error="form.fields.value.paymentAccountId"><select :id="x.id" v-model="v.paymentAccountId" class="input" :aria-describedby="x.describedby"><option value="">None</option><option v-for="a in data.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Customers">
      <div><h2 class="font-semibold">Customers</h2><p class="mt-1 text-sm text-quiet">Everyone has a private page with their plan and invoices. They can always cancel there.</p></div>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.signUp" type="checkbox" class="mt-0.5" /><span class="min-w-0"><span class="font-medium">New customers can start by themselves</span><span class="block text-quiet">They choose a plan that is marked for customers, and confirm it from their email.</span><a v-if="v.signUp" class="link break-all" :href="`/open/subscribe/${me?.companyId}`" target="_blank">{{ origin }}/open/subscribe/{{ me?.companyId }}</a></span></label>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.customerChange" type="checkbox" class="mt-0.5" /><span><span class="font-medium">They can change their plan and number of people</span><span class="block text-quiet">To plans that are marked for customers. They see the amount first.</span></span></label>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.customerPause" type="checkbox" class="mt-0.5" /><span class="font-medium">They can pause after the period they paid for</span></label>
      <FormField v-slot="x" label="Coupon for somebody who wants to cancel" help="They see it next to the button that cancels, once for each subscription. Only coupons with a number of periods are here." :error="form.fields.value.stayCouponId"><select :id="x.id" v-model="v.stayCouponId" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">No offer</option><option v-for="c in data.coupons" :key="c.id" :value="c.id">{{ c.name }}</option></select></FormField>
      <TextField v-if="v.stayCouponId" v-model="v.stayText" label="What to say with it" maxlength="500" :error="form.fields.value.stayText" />
      <TextField v-model="text.noticeDays" label="Tell them about a renewal, in days before" help="Enter 0 to send none. Short periods get no notice." inputmode="numeric" class="max-w-24" :error="form.fields.value.noticeDays" />
      <FormField v-slot="x" label="Text in every email" help="Such as how to pay." :error="form.fields.value.emailNote"><textarea :id="x.id" v-model="v.emailNote" class="input min-h-20" maxlength="5000" :aria-describedby="x.describedby" /></FormField>
    </section>
    <section class="panel p-5 sm:p-6" aria-label="Prices">
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.taxIncluded" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Prices include tax</span><span class="block text-quiet">This counts for new subscriptions. Older ones stay as they were made.</span></span></label>
    </section>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
  <IncomeSetting />
</template>
