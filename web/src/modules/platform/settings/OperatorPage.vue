<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment, formatNumber } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'
import { useForm } from '../../../core/ui/form'

/** For whoever runs this server for many companies. It shows how much they use, never what is in it. */
interface Plan { id: string | null; name: string; about: string; people: number | null; storageMb: number | null; modulesOff: string[]; forNew: boolean }
interface Tenant { id: string; name: string; country: string; since: string; ownerEmail: string | null; planId: string | null; heldAt: string | null; heldText: string | null; people: number; bytes: number; lastChange: string | null }

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['operator'], queryFn: () => get<{ plans: Plan[]; companies: Tenant[] }>('/api/operator') })
const modules = useQuery({ queryKey: ['modules'], queryFn: () => get<{ key: string; title: string; alwaysOn: boolean }[]>('/api/company/modules') })
const again = () => client.invalidateQueries({ queryKey: ['operator'] })
const search = ref('')
const shown = computed(() => (data.value?.companies ?? []).filter((c) => `${c.name} ${c.ownerEmail}`.toLowerCase().includes(search.value.trim().toLowerCase())))
const planOf = (c: Tenant) => data.value?.plans.find((p) => p.id === c.planId)
const megabytes = (bytes: number) => formatNumber(String(Math.ceil(bytes / 1048576)))
const of = (used: string | number, most: number | null | undefined) => (most ? `${used} of ${formatNumber(String(most))}` : String(used))

const setPlan = (c: Tenant, planId: string) => attempt(async () => { await put(`/api/operator/companies/${c.id}`, { planId: planId || null, held: !!c.heldAt, heldText: c.heldText }); await again() }, 'Saved')
const holding = ref<Tenant | null>(null)
const why = ref('')
function hold(c: Tenant) { holding.value = c; why.value = '' }
const release = (c: Tenant) => attempt(async () => { await put(`/api/operator/companies/${c.id}`, { planId: c.planId, held: false }); await again() }, 'It can work again')
const stop = useForm()
const saveHold = () => stop.submit(async () => {
  const c = holding.value!
  await put(`/api/operator/companies/${c.id}`, { planId: c.planId, held: true, heldText: why.value })
  holding.value = null
  await again()
})

const plan = ref<Plan | null>(null)
const form = useForm()
const { busy, problem, fields } = form
const edit = (p?: Plan) => (plan.value = reactive(p ? { ...p, modulesOff: [...p.modulesOff] } : { id: null, name: '', about: '', people: null, storageMb: null, modulesOff: [], forNew: false }))
const save = () => form.submit(async () => {
  const p = plan.value!
  const body = { ...p, people: p.people || null, storageMb: p.storageMb || null }
  await (p.id ? put(`/api/operator/plans/${p.id}`, body) : post('/api/operator/plans', body))
  plan.value = null
  await again()
})
const drop = () => attempt(async () => { await remove(`/api/operator/plans/${plan.value!.id}`); plan.value = null; await again() }, 'Removed')
const toggle = (key: string) => { const p = plan.value!; p.modulesOff = p.modulesOff.includes(key) ? p.modulesOff.filter((k) => k !== key) : [...p.modulesOff, key] }
</script>

<template>
  <PageHeader title="Operator" note="The companies on this server, and what each of them may use. You see how much they use, not what they keep in it.">
    <UButton @click="edit()">New plan</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-sm">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <section class="mb-6" aria-label="Plans">
      <p v-if="!data.plans.length" class="panel p-5 text-sm text-quiet">There are no plans yet, so no company has a limit.</p>
      <ul v-else class="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <li v-for="p in data.plans" :key="p.id!" class="panel flex flex-col p-4 text-sm">
          <div class="flex items-start justify-between gap-2"><h2 class="font-semibold break-words">{{ p.name }}</h2><UBadge v-if="p.forNew" color="info" variant="subtle">For new companies</UBadge></div>
          <p v-if="p.about" class="mt-1 text-quiet">{{ p.about }}</p>
          <p class="mt-2">{{ p.people ? `${formatNumber(String(p.people))} people` : 'Any number of people' }}, {{ p.storageMb ? `${formatNumber(String(p.storageMb))} MB of files` : 'any amount of files' }}, {{ p.modulesOff.length ? `without ${p.modulesOff.length} module${p.modulesOff.length > 1 ? 's' : ''}` : 'every module' }}</p>
          <p class="mt-1 text-quiet">{{ data.companies.filter((c) => c.planId === p.id).length }} companies</p>
          <UButton class="mt-3 self-start" size="sm" color="neutral" variant="outline" :aria-label="`Change ${p.name}`" @click="edit(p)">Change</UButton>
        </li>
      </ul>
    </section>
    <section class="panel" aria-label="Companies">
      <div class="border-b border-line p-4"><input v-model="search" type="search" class="input max-w-sm" placeholder="Search companies" aria-label="Search companies" /></div>
      <ul class="divide-y divide-line">
        <li v-for="c in shown" :key="c.id" class="grid gap-x-6 gap-y-3 p-4 text-sm md:grid-cols-[1fr_auto_auto] md:items-center">
          <div class="min-w-0">
            <p class="font-medium break-words">{{ c.name }}<UBadge v-if="c.heldAt" color="warning" variant="subtle" class="ml-2">On hold</UBadge></p>
            <p class="break-words text-quiet">{{ c.country }}, {{ c.ownerEmail ?? 'no owner' }}. {{ c.lastChange ? `Last change ${formatMoment(c.lastChange)}` : 'Not used yet' }}</p>
            <p :class="{ 'text-warning': (planOf(c)?.people ?? Infinity) <= c.people || (planOf(c)?.storageMb ?? Infinity) * 1048576 <= c.bytes }">{{ of(c.people, planOf(c)?.people) }} people, {{ of(megabytes(c.bytes), planOf(c)?.storageMb) }} MB of files</p>
          </div>
          <select class="input w-full md:w-44" :value="c.planId ?? ''" :aria-label="`Plan of ${c.name}`" @change="setPlan(c, ($event.target as HTMLSelectElement).value)"><option value="">No limits</option><option v-for="p in data.plans" :key="p.id!" :value="p.id">{{ p.name }}</option></select>
          <UButton class="justify-self-start" color="neutral" variant="outline" :aria-label="`${c.heldAt ? 'Let go' : 'Put on hold'}: ${c.name}`" @click="c.heldAt ? release(c) : hold(c)">{{ c.heldAt ? 'Let go' : 'Put on hold' }}</UButton>
        </li>
        <li v-if="!shown.length" class="p-4 text-sm text-quiet">No company fits.</li>
      </ul>
    </section>
  </template>

  <ModalDialog v-if="holding" :title="`Put ${holding.name} on hold`" @close="holding = null">
    <form class="space-y-4" @submit.prevent="saveHold">
      <p class="text-sm text-quiet">Its people can still look at everything and download it, but change nothing. Planned work, such as reminders, and its public pages keep running.</p>
      <FormField v-slot="x" label="What its people read"><textarea :id="x.id" v-model="why" class="input" rows="3" maxlength="300" placeholder="Please contact us about your account." /></FormField>
      <p v-if="stop.problem.value" role="alert" class="text-sm text-bad">{{ stop.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton color="neutral" variant="outline" @click="holding = null">Cancel</UButton><UButton type="submit" :loading="stop.busy.value">Put on hold</UButton></div>
    </form>
  </ModalDialog>
  <ModalDialog v-if="plan" :title="plan.id ? 'Change the plan' : 'New plan'" wide @close="plan = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Name" required :error="fields.name"><input :id="x.id" v-model="plan.name" class="input" maxlength="80" /></FormField>
      <FormField v-slot="x" label="Description" :error="fields.about"><input :id="x.id" v-model="plan.about" class="input" maxlength="500" /></FormField>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="People" help="Empty means no limit. Guests do not count." :error="fields.people"><input :id="x.id" v-model.number="plan.people" type="number" min="1" class="input" /></FormField>
        <FormField v-slot="x" label="Room for attached files, in MB" help="Empty means no limit." :error="fields.storageMb"><input :id="x.id" v-model.number="plan.storageMb" type="number" min="1" class="input" /></FormField>
      </div>
      <fieldset><legend class="mb-2 text-sm font-medium">Modules in this plan</legend>
        <div class="grid grid-cols-2 gap-x-4 text-sm sm:grid-cols-3"><label v-for="m in modules.data.value?.filter((m) => !m.alwaysOn)" :key="m.key" class="flex min-h-9 items-center gap-2.5"><input type="checkbox" :checked="!plan.modulesOff.includes(m.key)" @change="toggle(m.key)" />{{ m.title }}</label></div>
        <p v-if="fields.modulesOff" role="alert" class="mt-1 text-sm text-bad">{{ fields.modulesOff }}</p>
      </fieldset>
      <label class="flex items-center gap-2.5 text-sm"><input v-model="plan.forNew" type="checkbox" />New companies start with this plan</label>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <div class="flex justify-end gap-2"><UButton v-if="plan.id" class="mr-auto" color="error" variant="ghost" @click="drop">Remove</UButton><UButton color="neutral" variant="outline" @click="plan = null">Cancel</UButton><UButton type="submit" :loading="busy">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
