<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { fromName: string | null; replyTo: string | null; postalAddress: string | null; perHour: number; quietFrom: string | null; quietTo: string | null; bouncePercent: number; perPerson: number | null; approval: boolean; credit: string; creditDays: number }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['marketing-settings'], queryFn: () => get<{ settings: Settings; company: string; timeZone: string; topics: boolean }>('/api/m/marketing/settings') })
const form = useForm()
const s = ref<Settings>()
watch(data, (d) => { if (d) s.value = { ...d.settings } }, { immediate: true })
async function save() {
  if (!(await form.submit(() => put('/api/m/marketing/settings', { ...s.value, perHour: s.value!.perHour || 0, bouncePercent: s.value!.bouncePercent || 0, perPerson: s.value!.perPerson || null, creditDays: s.value!.creditDays || -1 })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['marketing-settings'] })
}
</script>

<template>
  <PageHeader title="Marketing settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data && s" class="max-w-2xl space-y-6">
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <h2 class="font-semibold">Who the mail comes from</h2>
      <FormField v-slot="x" label="Sender name" :error="form.fields.value.fromName" :help="`People see it in their list of mails. Empty means ${data.company}.`"><input :id="x.id" v-model="s.fromName" class="input" maxlength="100" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Answers go to" :error="form.fields.value.replyTo" help="An email address that somebody reads."><input :id="x.id" v-model="s.replyTo" type="email" class="input" autocomplete="off" placeholder="hello@example.com" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Name and postal address of the company" required :error="form.fields.value.postalAddress" help="Many countries require it by law. It stands under every campaign mail, and no campaign starts without it."><textarea :id="x.id" v-model="s.postalAddress" class="input min-h-24" maxlength="500" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <h2 class="border-t border-line pt-5 font-semibold">Speed and quiet hours</h2>
      <FormField v-slot="x" label="Most campaign mails in an hour" :error="form.fields.value.perHour" help="For all campaigns together, spread over the hour. Start low with a new sender address, and ask your mail provider for their limit."><input :id="x.id" v-model.number="s.perHour" type="number" min="1" max="20000" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Most campaign mails to one person in 7 days" :error="form.fields.value.perPerson" help="Whoever got this many already is left out, and the results say so. Leave it empty for no limit."><input :id="x.id" v-model.number="s.perPerson" type="number" min="1" max="50" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="Send nothing from" :error="form.fields.value.quietFrom"><input :id="x.id" v-model="s.quietFrom" type="time" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Until" :error="form.fields.value.quietTo"><input :id="x.id" v-model="s.quietTo" type="time" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      </div>
      <p class="text-sm text-quiet">In your company's time zone, {{ data.timeZone }}. Leave both empty to send at any hour.</p>
      <FormField v-slot="x" label="Pause a campaign when more comes back than, %" :error="form.fields.value.bouncePercent" help="Counted from the fifth mail that comes back."><input :id="x.id" v-model.number="s.bouncePercent" type="number" min="1" max="100" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <h2 class="border-t border-line pt-5 font-semibold">Income from campaigns</h2>
      <FormField v-slot="x" label="When a customer used several campaigns, count" :error="form.fields.value.credit" help="The report “Which campaign gets the credit” shows all four next to each other."><select :id="x.id" v-model="s.credit" class="input" :aria-describedby="x.describedby"><option value="LAST">The one used last</option><option value="FIRST">The one used first</option><option value="EVEN">All of them evenly</option><option value="NEWER">All of them, newer ones more</option></select></FormField>
      <FormField v-slot="x" label="A link or form counts for how many days" :error="form.fields.value.creditDays"><input :id="x.id" v-model.number="s.creditDays" type="number" min="1" max="365" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <h2 class="border-t border-line pt-5 font-semibold">Approval</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="s.approval" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Another person approves each campaign before it starts<span class="block text-quiet">Who approves cannot also start it. After any change to the campaign or its email it needs a new yes.</span></span></label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
    <section class="panel space-y-2 p-5 text-sm sm:p-6">
      <h2 class="font-semibold">Mail that comes back, complaints and answers</h2>
      <p class="text-quiet">Your mail provider has to hand these in with an API key. Without that, addresses that do not work are only noticed when the mail server refuses them at once. The manual says how to connect it.</p>
    </section>
  </div>
</template>
