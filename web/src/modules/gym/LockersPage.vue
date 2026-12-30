<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many } from './kit'

/** All lockers as a map. A click rents a free one or shows who has it. */
interface Box { id: string; name: string; area: string | null; size: string | null; price: string | null; broken: boolean; rent: string | null; member: string | null; memberName: string | null; since: string | null; lastDay: string | null; key: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['gym', 'lockers'], queryFn: () => get<{ lockers: Box[]; canRent: boolean; canCharge: boolean }>('/api/gym/lockers') })
const areas = computed(() => { const all = new Map<string, Box[]>(); for (const l of data.value?.lockers ?? []) all.set(l.area ?? 'Lockers', [...(all.get(l.area ?? 'Lockers') ?? []), l]); return [...all] })
const late = (l: Box) => !!l.lastDay && l.lastDay < today()
const state = (l: Box) => (l.rent ? (late(l) ? 'Time is over' : (l.memberName ?? 'Taken')) : l.broken ? 'Broken' : 'Free')
const chosen = ref<Box | null>(null)
const member = ref<string | null>(null)
const f = reactive({ firstDay: today(), lastDay: '', keyNumber: '' })
const form = useForm()
function open(l: Box) { chosen.value = l; member.value = null; Object.assign(f, { firstDay: today(), lastDay: '', keyNumber: '' }) }
const refresh = () => Promise.all(['gym', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
async function rent() { if (await form.submit(() => post('/api/records/gym.rent', { lockerId: chosen.value!.id, memberId: member.value, firstDay: f.firstDay || null, lastDay: f.lastDay || null, keyNumber: f.keyNumber.trim() || null }))) { chosen.value = null; toast('Rented'); await refresh() } }
const end = (l: Box) => attempt(async () => { await post(`/api/records/gym.rent/${l.rent}/actions/end`); chosen.value = null; await refresh() }, 'The locker is free again')
const charge = () => attempt(async () => { const n = (await post<{ count: number }>('/api/gym/lockers/charge')).count; toast(n ? `${many(n, 'month')} put on the bills` : 'Everything is on the bills already'); await refresh() })
</script>

<template>
  <PageHeader title="Locker room" :note="data?.lockers.length ? `${data.lockers.filter((l) => !l.rent && !l.broken).length} of ${data.lockers.length} are free` : undefined"><UButton v-if="data?.canCharge && data.lockers.some((l) => l.rent)" color="neutral" variant="outline" icon="i-lucide-receipt" @click="charge">Charge the rent</UButton><UButton v-if="can('gym.locker.create')" icon="i-lucide-plus" to="/r/gym.locker/new">Add a locker</UButton></PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.lockers.length" class="panel p-6 text-sm">There are no lockers yet. You can add many at once with Import on their list.</p>
  <div v-else class="space-y-6 text-sm">
    <section v-for="[area, list] in areas" :key="area" class="panel p-4" :aria-label="area"><h2 class="font-semibold">{{ area }}</h2><div class="mt-3 grid grid-cols-3 gap-2 sm:grid-cols-6 lg:grid-cols-8">
      <button v-for="l in list" :key="l.id" type="button" class="min-h-20 rounded-md border p-2 text-left hover:border-brand" :class="l.rent ? (late(l) ? 'border-(--ui-error) bg-error/10' : 'border-brand/40 bg-brand/10') : l.broken ? 'border-dashed border-line text-quiet' : 'border-line'" :aria-label="`Locker ${l.name}, ${state(l)}`" @click="open(l)"><span class="flex items-center justify-between"><strong>{{ l.name }}</strong><UIcon :name="l.rent ? 'i-lucide-lock' : l.broken ? 'i-lucide-wrench' : 'i-lucide-lock-open'" class="size-4 text-quiet" /></span><span class="mt-1 block truncate text-xs" :class="late(l) ? 'text-bad' : 'text-quiet'">{{ state(l) }}</span></button></div></section>
  </div>
  <ModalDialog v-if="chosen" :title="`Locker ${chosen.name}`" @close="chosen = null">
    <div v-if="chosen.rent" class="space-y-3 text-sm"><p><RouterLink :to="`/r/gym.member/${chosen.member}`" class="link font-medium">{{ chosen.memberName }}</RouterLink> has it since {{ formatDate(chosen.since!) }}{{ chosen.lastDay ? `, until ${formatDate(chosen.lastDay)}` : '' }}.</p><p v-if="chosen.key">Key {{ chosen.key }}</p><div class="flex justify-end gap-2"><UButton color="neutral" variant="outline" :to="`/r/gym.rent/${chosen.rent}`">Open the rent</UButton><UButton v-if="can('gym.rent.edit')" @click="end(chosen)">Is given back</UButton></div></div>
    <div v-else-if="chosen.broken || !data?.canRent" class="space-y-3 text-sm"><p>{{ chosen.broken ? 'It is broken.' : 'It is free.' }}</p><UButton color="neutral" variant="outline" :to="`/r/gym.locker/${chosen.id}`">Open the locker</UButton></div>
    <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="rent"><p class="text-quiet">{{ [chosen.size, chosen.price ? `${formatMoney(chosen.price)} each month` : 'No rent'].filter(Boolean).join(', ') }}</p><FormField v-slot="x" label="Member" required :error="form.fields.value.memberId"><LinkInput :id="x.id" v-model="member" link-to="gym.member" /></FormField><div class="grid grid-cols-2 gap-4"><TextField v-model="f.firstDay" label="First day" type="date" :error="form.fields.value.firstDay" /><TextField v-model="f.lastDay" label="Last day" type="date" help="Empty until it is ended." :error="form.fields.value.lastDay" /></div><TextField v-model="f.keyNumber" label="Key or lock number" maxlength="40" />
      <p v-if="form.fields.value.lockerId || (form.problem.value && !Object.keys(form.fields.value).length)" role="alert" class="text-bad">{{ form.fields.value.lockerId ?? form.problem.value }}</p><div class="flex justify-between gap-2"><UButton type="button" color="neutral" variant="ghost" :to="`/r/gym.locker/${chosen.id}`">Open the locker</UButton><UButton type="submit" :loading="form.busy.value">Rent it</UButton></div></form>
  </ModalDialog>
</template>
