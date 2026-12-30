<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt, toast } from '../../core/ui/toast'
import BusyBars from './BusyBars.vue'
import { STATES, many, type Warning } from './kit'

/** The front desk: a card or a name, what to know about the person, and who is here. */
interface Here { member: string; name: string; photo: string | null; number: string; since: string; visit: string | null }
interface Found { id: string; name: string; number: string; photo: string | null; plan: string | null; state: string; phone: string | null }
interface Desk {
  inside: Here[]; places: number | null; today: number; usual: string; classes: { id: string; name: string; time: string; minutes: number; booked: number; capacity: number; who: string | null }[]; birthdays: { id: string; name: string }[]
  trials: { id: string; name: string; at: string | null; state: string; phone: string | null }[]; freeLockers: number; risks: number; busy: string[]
}
interface In { in: boolean; again: boolean; warnings: Warning[]; visit: string | null }
const client = useQueryClient()
const { data: d, error } = useQuery({ queryKey: ['gym', 'desk'], queryFn: () => get<Desk>('/api/gym/desk'), refetchInterval: 20_000 })
const search = ref('')
const { data: found } = useQuery({ queryKey: computed(() => ['gym', 'find', search.value.trim()]), queryFn: () => get<Found[]>(`/api/gym/find?q=${encodeURIComponent(search.value.trim())}`), enabled: computed(() => search.value.trim().length > 1), placeholderData: (x) => x })
const last = ref<(In & { member: string; name: string }) | null>(null)
const why = ref('')
const asking = ref(false)
async function enter(member: string, name: string, reason: string | null = null) {
  await attempt(async () => {
    const r = await post<In>(`/api/gym/members/${member}/in`, { why: reason })
    last.value = { ...r, member, name }
    asking.value = false
    why.value = ''
    search.value = ''
    await client.invalidateQueries({ queryKey: ['gym', 'desk'] })
  })
}
async function scan(code: string) {
  await attempt(async () => {
    const list = await get<Found[]>(`/api/gym/find?q=${encodeURIComponent(code)}`)
    if (list.length === 1) await enter(list[0]!.id, list[0]!.name)
    else if (list.length) search.value = code
    else toast('Nobody has this card or number.', true)
  })
}
const out = (v: string) => attempt(async () => { await post(`/api/gym/visits/${v}/out`); await client.invalidateQueries({ queryKey: ['gym', 'desk'] }) })
const wrong = (v: string) => attempt(async () => { await remove(`/api/gym/visits/${v}`); last.value = null; await client.invalidateQueries({ queryKey: ['gym'] }) }, 'Taken back')
const full = computed(() => (d.value?.places ? Math.round((d.value.inside.length / d.value.places) * 100) : null))
const hour = new Date().getHours()
</script>

<template>
  <PageHeader title="Front desk"><UButton v-if="can('gym.trial.create')" color="neutral" variant="outline" icon="i-lucide-sparkles" to="/r/gym.trial/new">Trial visit</UButton><UButton v-if="can('gym.member.create')" icon="i-lucide-plus" to="/r/gym.member/new">New member</UButton></PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 gap-6 text-sm lg:grid-cols-[minmax(0,1fr)_20rem]">
    <div class="space-y-6">
      <section class="panel space-y-3 p-4" aria-label="Let somebody in">
        <h2 class="font-semibold">Let somebody in</h2>
        <ScanBox @scan="scan" />
        <input v-model="search" class="input" type="search" placeholder="Or look for a name, number or phone" aria-label="Look for a member" autocomplete="off">
        <ul v-if="search.trim().length > 1 && found" class="divide-y divide-line"><li v-for="f in found" :key="f.id" class="flex items-center gap-3 py-2"><span class="min-w-0 flex-1"><RouterLink :to="`/r/gym.member/${f.id}`" class="link font-medium">{{ f.name }}</RouterLink><span class="block truncate text-xs text-quiet">{{ [f.number, f.plan ?? 'No membership', f.plan && f.state !== 'ACTIVE' ? STATES[f.state] : ''].filter(Boolean).join(', ') }}</span></span><UButton size="sm" :aria-label="`Let ${f.name} in`" @click="enter(f.id, f.name)">Comes in</UButton></li>
          <li v-if="!found.length" class="py-2 text-quiet">Nobody has this name.</li></ul>
        <div v-if="last" class="rounded-lg border-l-4 p-4" :class="!last.in ? 'border-l-(--ui-error) bg-error/10' : last.warnings.length ? 'border-l-(--ui-warning) bg-warning/10' : 'border-l-(--ui-success) bg-success/10'" role="status">
          <div class="flex items-start justify-between gap-3"><p class="text-base font-semibold"><RouterLink :to="`/r/gym.member/${last.member}`" class="hover:underline">{{ last.name }}</RouterLink>{{ last.in ? (last.again ? ' is here already' : ' is in') : ' cannot come in' }}</p><UButton color="neutral" variant="ghost" size="sm" icon="i-lucide-x" aria-label="Close" @click="last = null" /></div>
          <ul v-if="last.warnings.length" class="mt-1 space-y-0.5"><li v-for="w in last.warnings" :key="w.text" :class="w.stop && 'font-medium'">{{ w.text }}</li></ul>
          <div class="mt-3 flex gap-2"><UButton v-if="!last.in" size="sm" color="neutral" variant="outline" @click="asking = true">Let them in all the same</UButton><UButton v-else-if="last.visit && !last.again" size="sm" color="neutral" variant="outline" @click="wrong(last.visit)">That was wrong</UButton></div>
        </div>
      </section>
      <section class="panel p-4" aria-label="Here now">
        <div class="flex items-baseline justify-between gap-2"><h2 class="font-semibold">Here now</h2><span class="text-quiet">{{ d.inside.length }}{{ d.places ? ` of ${d.places}` : '' }}</span></div>
        <div v-if="full !== null" class="mt-2 h-2 overflow-hidden rounded-full bg-line" role="progressbar" aria-label="How full it is" :aria-valuenow="Math.min(100, full)" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full" :class="full >= 90 ? 'bg-(--ui-error)' : full >= 70 ? 'bg-warning' : 'bg-brand'" :style="{ width: `${Math.min(100, full)}%` }" /></div>
        <p v-if="!d.inside.length" class="mt-3 text-quiet">Nobody is here.</p>
        <ul v-else class="mt-2 grid grid-cols-1 gap-x-6 sm:grid-cols-2"><li v-for="h in d.inside" :key="h.member" class="flex items-center gap-3 border-b border-line py-2"><img v-if="h.photo" :src="`/api/files/${h.photo}`" alt="" class="size-9 rounded-full object-cover"><span v-else class="grid size-9 shrink-0 place-items-center rounded-full bg-brand/10 text-xs font-semibold text-brand" aria-hidden="true">{{ h.name.split(' ').map((x) => x[0]).slice(0, 2).join('') }}</span>
          <span class="min-w-0 flex-1"><RouterLink :to="`/r/gym.member/${h.member}`" class="link block truncate font-medium">{{ h.name }}</RouterLink><span class="text-xs text-quiet">since {{ formatMoment(h.since).split(', ').at(-1) }}</span></span><UButton v-if="h.visit" size="sm" color="neutral" variant="ghost" :aria-label="`${h.name} leaves`" @click="out(h.visit)">Leaves</UButton></li></ul>
      </section>
      <section class="panel p-4" aria-label="Classes today"><h2 class="font-semibold">Classes today</h2><p v-if="!d.classes.length" class="mt-2 text-quiet">No classes today. <RouterLink v-if="can('bookings.session.create')" to="/r/bookings.session/new" class="link">Plan one</RouterLink></p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="c in d.classes" :key="c.id" class="flex items-center gap-3 py-2"><span class="w-12 shrink-0 tabular-nums">{{ c.time }}</span><span class="min-w-0 flex-1"><RouterLink :to="`/r/bookings.session/${c.id}`" class="link font-medium">{{ c.name }}</RouterLink><span class="block text-xs text-quiet">{{ [c.who, `${c.minutes} minutes`].filter(Boolean).join(', ') }}</span></span><span :class="c.booked >= c.capacity ? 'font-medium text-warning' : 'text-quiet'">{{ c.booked >= c.capacity ? 'Full' : `${c.booked} of ${c.capacity}` }}</span></li></ul></section>
    </div>
    <div class="space-y-6">
      <section class="panel p-4" aria-label="Today"><h2 class="font-semibold">Today</h2><dl class="mt-3 grid grid-cols-2 gap-2 text-center"><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">Came</dt><dd class="text-lg font-semibold">{{ d.today }}</dd></div><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">Usual for a day like this</dt><dd class="text-lg font-semibold">{{ formatNumber(d.usual) }}</dd></div></dl>
        <BusyBars class="mt-4" :hours="d.busy" :now="hour" /><RouterLink v-if="d.risks" to="/gym/care" class="link mt-4 flex items-center gap-2"><UIcon name="i-lucide-heart-handshake" class="size-4" />{{ many(d.risks, 'member') }} may leave</RouterLink><RouterLink v-if="can('gym.locker.view')" to="/gym/lockers" class="link mt-2 flex items-center gap-2"><UIcon name="i-lucide-lock-open" class="size-4" />{{ many(d.freeLockers, 'free locker') }}</RouterLink></section>
      <section v-if="d.trials.length" class="panel p-4" aria-label="Trial visits"><h2 class="font-semibold">Trial visits</h2><ul class="mt-2 divide-y divide-line"><li v-for="t in d.trials" :key="t.id" class="py-2"><RouterLink :to="`/r/gym.trial/${t.id}`" class="link font-medium">{{ t.name }}</RouterLink><span class="block text-xs" :class="t.at ? 'text-quiet' : 'text-warning'">{{ t.at ? formatMoment(t.at) : `Needs a time${t.phone ? `, ${t.phone}` : ''}` }}{{ t.state === 'CAME' ? ', was here' : '' }}</span></li></ul></section>
      <section v-if="d.birthdays.length" class="panel p-4" aria-label="Birthdays"><h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-cake" class="size-4 text-brand" />Birthday today</h2><ul class="mt-2"><li v-for="b in d.birthdays" :key="b.id"><RouterLink :to="`/r/gym.member/${b.id}`" class="link">{{ b.name }}</RouterLink></li></ul></section>
    </div>
  </div>
  <ModalDialog v-if="asking && last" :title="`Let ${last.name} in`" @close="asking = false"><form class="space-y-4 text-sm" @submit.prevent="enter(last!.member, last!.name, why)"><TextField v-model="why" label="Why" required maxlength="300" placeholder="Such as: pays tomorrow" /><div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="asking = false">Cancel</UButton><UButton type="submit" :disabled="!why.trim()">Let them in</UButton></div></form></ModalDialog>
</template>
