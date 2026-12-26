<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { formatDate, formatMoney, formatMoment, formatNumber } from '../../core/format'
import { me } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import { act, again, chooseMap, closePage, drive, forget, keepPage, knownAt, loadProblem, mapApp, online, openPage, phase, placeProblem, readyOffline, refresh, refused, share, signedOut, unsent, waiting } from './drive'
import StopCard from './StopCard.vue'
import { clock, count, isOpen, kinds, mapApps, type MapApp } from './stops'
import type { DriveRoute, Unsent } from './types'

/** The phone of a driver. It opens and works without a connection. */
const tab = ref<'route' | 'cash' | 'more'>('route')
const failed = ref('')
onMounted(async () => {
  document.title = 'My route'
  try { await openPage() } catch { failed.value = 'This browser cannot keep your route on this phone. Use a normal window, not a private one.' }
})
onBeforeUnmount(closePage)
watch(phase, (p) => { if (p === 'ready') void keepPage() })

const order = { RUNNING: 0, PLANNED: 1, DONE: 2 }
const routes = computed(() => [...(drive.value?.routes ?? [])].sort((a, b) => order[a.state] - order[b.state] || a.date.localeCompare(b.date)))
const picked = ref('')
const route = computed(() => routes.value.find((r) => r.id === picked.value) ?? routes.value[0])
const open = computed(() => route.value?.stops.filter((s) => isOpen(s.stop)) ?? [])
const chosen = ref('')
// Someone who stands at a door goes on with that stop, whatever the order says.
const current = computed(() => open.value.find((s) => s.stop.id === chosen.value) ?? open.value.find((s) => s.stop.state === 'ARRIVED') ?? open.value[0])
watch(() => open.value.map((s) => s.stop.id).join(), () => { if (!open.value.some((s) => s.stop.id === chosen.value)) chosen.value = '' })
const place = (id: string) => (route.value?.stops.findIndex((s) => s.stop.id === id) ?? 0) + 1
const total = (r: DriveRoute) => r.stops.reduce((n, s) => n + s.stop.parcels, 0)
const tooEarly = computed(() => !!route.value && !!drive.value && route.value.date > drive.value.today)
const begin = () => act(`Start ${route.value!.number}`, { kind: 'START', routeId: route.value!.id })
const accept = () => act(`Accept ${route.value!.number}`, { kind: 'ACCEPT', routeId: route.value!.id })
const ending = ref(false)
// Every point needs an answer, so nobody passes the check without looking.
const checking = ref(false)
const answers = ref<Record<string, 'fine' | 'wrong'>>({})
const remark = ref('')
const mustCheck = computed(() => !!route.value?.checkPoints?.length && !route.value.checked)
function openCheck() { answers.value = {}; remark.value = ''; checking.value = true }
function saveCheck() {
  checking.value = false
  void act(`Vehicle check for ${route.value!.number}`, { kind: 'CHECK', routeId: route.value!.id, wrong: route.value!.checkPoints.filter((p) => answers.value[p] === 'wrong'), note: remark.value.trim() || null })
}
// Comma or point, as the keyboard gives it.
const warmth = ref('')
const measured = computed(() => warmth.value.trim().replace(',', '.'))
function saveWarmth() {
  void act(`Temperature ${measured.value} °C`, { kind: 'TEMPERATURE', routeId: route.value!.id, celsius: measured.value })
  warmth.value = ''
}
function end() {
  ending.value = false
  void act(`Finish ${route.value!.number}`, { kind: 'END', routeId: route.value!.id })
}
const removing = ref<Unsent | null>(null)
const busy = ref(false)
async function setShare(on: boolean) {
  busy.value = true
  await attempt(() => share(on), on ? 'The office can see where you are during a route' : 'Your place is no longer shared')
  busy.value = false
}
const status = computed(() => (signedOut.value ? 'Sign in again' : online.value ? (waiting.value ? 'Sending' : 'Up to date') : 'No connection'))
</script>

<template>
  <div class="mx-auto flex min-h-dvh w-full max-w-xl flex-col">
    <header class="sticky top-0 z-10 border-b border-line bg-panel px-4 py-2.5">
      <div class="flex items-center justify-between gap-3">
        <div class="min-w-0"><h1 class="truncate font-semibold">{{ drive?.me?.name ?? me?.name }}</h1><p class="truncate text-xs text-quiet">{{ drive?.company }}</p></div>
        <button type="button" class="flex min-h-11 shrink-0 items-center gap-1.5 rounded-lg px-2 text-sm" :class="online && !signedOut ? 'text-quiet' : 'font-medium text-warning'" @click="refresh()"><UIcon :name="signedOut ? 'i-lucide-log-in' : online ? (waiting ? 'i-lucide-refresh-cw' : 'i-lucide-cloud-check') : 'i-lucide-wifi-off'" class="size-4.5" /><span role="status">{{ status }}{{ waiting ? `, ${waiting} to send` : '' }}</span></button>
      </div>
    </header>

    <main class="flex-1 space-y-4 p-4 pb-24">
      <p v-if="failed" role="alert" class="panel p-5 text-bad">{{ failed }}</p>
      <div v-else-if="phase === 'other'" class="panel p-6"><h2 class="font-semibold">Your route is open in another tab</h2><p class="mt-1 text-sm text-quiet">Close it there, then load this page again.</p></div>
      <USkeleton v-else-if="phase === 'loading' && !drive" class="h-80 rounded-xl" aria-label="Loading" />
      <p v-else-if="!drive" role="alert" class="panel p-5 text-sm">{{ loadProblem || 'There is no connection, and your route is not on this phone yet.' }}</p>
      <div v-else-if="!drive.me" class="panel p-6"><h2 class="font-semibold">You are not set up as a driver</h2><p class="mt-1 text-sm text-quiet">Ask the office to choose you under Delivery, Drivers, in the field "Signs in as".</p><UButton class="mt-4" color="neutral" variant="outline" to="/">Back to the app</UButton></div>
      <template v-else>
        <p v-if="signedOut" class="panel p-4 text-sm">You are signed out. Everything you do is kept on this phone. <a class="link" href="/sign-in?next=/driver">Sign in</a> to send it.</p>
        <section v-if="refused.length" class="panel border-bad/50 p-4" aria-label="Not accepted">
          <h2 class="flex items-center gap-2 font-semibold text-bad"><UIcon name="i-lucide-triangle-alert" class="size-5" />The office did not get this</h2>
          <ul class="mt-2 divide-y divide-line text-sm"><li v-for="u in refused" :key="u.at" class="py-3"><p class="font-medium">{{ u.title }}, {{ clock(u.act.at) }}</p><p class="text-quiet">{{ u.problem }}</p><div class="mt-2 flex gap-2"><UButton class="min-h-11" color="neutral" variant="outline" @click="again(u)">Send again</UButton><UButton class="min-h-11" color="neutral" variant="ghost" @click="removing = u">Remove</UButton></div></li></ul>
        </section>

        <template v-if="tab === 'route'">
          <div v-if="routes.length > 1" class="flex gap-2 overflow-x-auto" role="group" aria-label="Your routes"><button v-for="r in routes" :key="r.id" type="button" class="min-h-11 shrink-0 rounded-lg border px-3 text-sm" :class="route === r ? 'border-brand font-medium text-brand' : 'border-line text-quiet'" :aria-pressed="route === r" @click="picked = r.id">{{ r.date === drive.today ? 'Today' : formatDate(r.date) }}, {{ r.number }}</button></div>
          <div v-if="!route" class="panel p-8 text-center"><UIcon name="i-lucide-coffee" class="size-8 text-quiet" /><h2 class="mt-2 font-semibold">Nothing planned for you</h2><p class="mt-1 text-sm text-quiet">New work shows up here by itself.</p></div>
          <template v-else>
            <section class="panel p-4" aria-label="Your route">
              <div class="flex items-start justify-between gap-3"><div><h2 class="font-semibold">{{ route.date === drive.today ? 'Today' : formatDate(route.date) }}</h2><p class="text-sm text-quiet">{{ route.number }} · {{ route.vehicle ?? 'No vehicle' }}</p></div><p class="text-right text-sm tabular-nums"><span class="block text-lg font-semibold">{{ route.stops.length - open.length }} of {{ route.stops.length }}</span><span class="text-quiet">stops done</span></p></div>
              <div class="mt-3 h-1.5 overflow-hidden rounded-full bg-raised"><div class="h-full bg-brand" :style="{ width: `${route.stops.length ? ((route.stops.length - open.length) / route.stops.length) * 100 : 0}%` }" /></div>
              <template v-if="route.state === 'PLANNED'">
                <p class="mt-3 text-sm">Leave at {{ route.startTime }} with {{ count(total(route), 'parcel') }}. About {{ formatNumber(route.km) }} km in straight lines, back around {{ clock(route.end) }}.</p>
                <p v-if="tooEarly" class="mt-3 text-sm text-quiet">You can start on {{ formatDate(route.date) }}.</p>
                <div class="mt-3 grid gap-2"><UButton v-if="!route.acceptedAt" size="xl" block class="min-h-13" color="neutral" variant="outline" @click="accept">Accept this route</UButton><UButton v-if="!tooEarly && mustCheck" size="xl" block class="min-h-13" icon="i-lucide-clipboard-check" @click="openCheck">Check the vehicle</UButton><UButton v-else-if="!tooEarly" size="xl" block class="min-h-13" icon="i-lucide-play" :disabled="!open.length" @click="begin">Start the route</UButton></div>
              </template>
              <UButton v-else-if="route.state === 'RUNNING'" size="xl" block class="mt-3 min-h-12" :color="open.length ? 'neutral' : 'primary'" :variant="open.length ? 'ghost' : 'solid'" icon="i-lucide-flag" @click="ending = true">I am back at the depot</UButton>
              <p v-else class="mt-3 flex items-center gap-2 text-sm"><UIcon name="i-lucide-circle-check" class="size-5 text-success" />This route is finished. Thank you.</p>
            </section>
            <StopCard v-if="current" :key="current.stop.id" :stop="current" :running="route.state === 'RUNNING'" :place="place(current.stop.id)" />
            <form v-if="route.state === 'RUNNING' && route.cold" class="panel p-4" aria-label="Temperature" @submit.prevent="saveWarmth">
              <label for="warmth" class="text-sm font-medium">Temperature in the vehicle, °C</label>
              <div class="mt-2 flex gap-2"><input id="warmth" v-model="warmth" class="input min-h-11 min-w-0 flex-1" inputmode="text" autocomplete="off" placeholder="Such as 4.5 or -18" /><UButton type="submit" class="min-h-11" :disabled="!/^-?\d{1,3}(\.\d{1,2})?$/.test(measured)">Save</UButton></div>
            </form>
            <section v-if="route.stops.length" class="panel" aria-label="All stops">
              <h2 class="border-b border-line px-4 py-3 font-semibold">All stops</h2>
              <ol class="divide-y divide-line">
                <li v-for="(s, i) in route.stops" :key="s.stop.id">
                  <component :is="isOpen(s.stop) ? 'button' : 'div'" :type="isOpen(s.stop) ? 'button' : undefined" class="flex min-h-14 w-full items-center gap-3 px-4 py-2 text-left" :class="current === s && 'bg-brand/5'" :aria-current="current === s || undefined" @click="isOpen(s.stop) && (chosen = s.stop.id)">
                    <span class="grid size-7 shrink-0 place-items-center rounded-full bg-raised text-sm font-semibold tabular-nums"><UIcon v-if="s.stop.state === 'DONE'" name="i-lucide-check" class="size-4 text-success" /><UIcon v-else-if="s.stop.state === 'FAILED'" name="i-lucide-x" class="size-4 text-bad" /><template v-else>{{ i + 1 }}</template></span>
                    <span class="min-w-0 flex-1"><span class="block truncate font-medium">{{ s.stop.recipient }}</span><span class="block truncate text-sm text-quiet">{{ s.stop.state === 'FAILED' ? s.failedBecause : `${s.stop.kind === 'DELIVER' ? '' : `${kinds[s.stop.kind]}: `}${s.stop.address}` }}</span></span>
                    <span class="shrink-0 text-sm text-quiet tabular-nums">{{ clock(s.stop.finishedAt ?? s.stop.eta) }}</span>
                  </component>
                </li>
              </ol>
            </section>
          </template>
        </template>

        <template v-else-if="tab === 'cash' && drive.purse">
          <section class="panel p-5" aria-label="Your cash"><p class="text-sm text-quiet">Cash you have now</p><p class="text-3xl font-semibold tabular-nums">{{ drive.currency }} {{ formatMoney(drive.purse.held) }}</p><p class="mt-1 text-sm text-quiet">Give it to the office. They write it down, and it goes off this amount.</p></section>
          <section class="panel" aria-label="Cash lines"><h2 class="border-b border-line px-4 py-3 font-semibold">Lately</h2><p v-if="!drive.cash.length" class="p-4 text-sm text-quiet">Nothing yet.</p><ul class="divide-y divide-line"><li v-for="c in drive.cash" :key="c.id" class="flex justify-between gap-3 px-4 py-3 text-sm"><span class="min-w-0"><span class="block font-medium">{{ c.kind === 'COLLECTED' ? c.why ? `Corrected: ${c.jobNumber}` : c.jobNumber : c.why ?? 'Handed over' }}</span><span class="text-quiet">{{ formatMoment(c.at) }}</span></span><span class="shrink-0 tabular-nums">{{ c.kind === 'COLLECTED' ? '' : Number(c.amount) > 0 ? '−' : '+' }}{{ formatMoney(c.amount.replace(c.kind === 'COLLECTED' ? '' : '-', '')) }}</span></li></ul></section>
        </template>

        <template v-else>
          <section class="panel space-y-3 p-5 text-sm" aria-label="Your place">
            <label class="flex min-h-11 items-center gap-3"><input type="checkbox" :checked="drive.me.shareLocation" :disabled="busy || !online" @change="setShare(($event.target as HTMLInputElement).checked)" /><span class="font-medium">Let the office see where I am during a route</span></label>
            <p class="text-quiet">Only you decide this. It works only while a route is running and this page is open, never before or after. The places are deleted after {{ count(drive.locationDays, 'day') }}. Customers never see them.</p>
            <p v-if="placeProblem && drive.me.shareLocation" class="text-warning">{{ placeProblem }}</p>
          </section>
          <section class="panel p-5" aria-label="Map"><label class="text-sm font-medium" for="driver-map">Navigate with</label><select id="driver-map" class="input mt-1.5 min-h-11" :value="mapApp" @change="chooseMap(($event.target as HTMLSelectElement).value as MapApp)"><option value="">Ask me</option><option v-for="(app, key) in mapApps" :key="key" :value="key">{{ app.title }}</option></select></section>
          <section class="panel space-y-1 p-5 text-sm" aria-label="This phone"><p>{{ readyOffline ? 'This page also opens without a connection.' : 'Keep this page open while you have no connection.' }}</p><p v-if="knownAt" class="text-quiet">Newest route from {{ formatMoment(knownAt) }}.</p><p v-if="unsent.length" class="text-quiet">Do not sign out or clear this browser before everything is sent.</p><UButton class="mt-3 min-h-11" color="neutral" variant="outline" icon="i-lucide-arrow-left" to="/">Back to the app</UButton></section>
        </template>
      </template>
    </main>

    <nav v-if="drive?.me" class="fixed inset-x-0 bottom-0 z-10 border-t border-line bg-panel" aria-label="Driver"><div class="mx-auto grid max-w-xl grid-cols-3"><button v-for="[key, title, icon] in [['route', 'Route', 'i-lucide-route'], ['cash', 'Cash', 'i-lucide-banknote'], ['more', 'More', 'i-lucide-settings-2']] as const" :key="key" type="button" class="flex min-h-14 flex-col items-center justify-center gap-0.5 text-xs" :class="tab === key ? 'font-medium text-brand' : 'text-quiet'" :aria-current="tab === key ? 'page' : undefined" @click="tab = key"><UIcon :name="icon" class="size-5" />{{ title }}</button></div></nav>

    <ModalDialog v-if="ending && route" title="Finish the route?" @close="ending = false">
      <p class="text-sm">{{ open.length ? `${count(open.length, 'stop is', 'stops are')} not done. They go back to the office, and so do the parcels.` : 'Parcels that you could not deliver are at the depot from now on.' }}</p>
      <div class="mt-5 grid gap-2"><UButton size="xl" block class="min-h-13" @click="end">Yes, finish it</UButton><UButton size="xl" block class="min-h-13" color="neutral" variant="outline" @click="ending = false">Not yet</UButton></div>
    </ModalDialog>
    <ModalDialog v-if="checking && route" :title="`Check ${route.vehicle}`" @close="checking = false">
      <ul class="divide-y divide-line">
        <li v-for="p in route.checkPoints" :key="p" class="flex items-center justify-between gap-3 py-2">
          <span class="min-w-0 text-sm font-medium">{{ p }}</span>
          <span class="flex shrink-0 gap-2" role="group" :aria-label="p"><UButton class="min-h-11" :color="answers[p] === 'fine' ? 'primary' : 'neutral'" :variant="answers[p] === 'fine' ? 'solid' : 'outline'" :aria-pressed="answers[p] === 'fine'" @click="answers[p] = 'fine'">Fine</UButton><UButton class="min-h-11" :color="answers[p] === 'wrong' ? 'error' : 'neutral'" :variant="answers[p] === 'wrong' ? 'solid' : 'outline'" :aria-pressed="answers[p] === 'wrong'" @click="answers[p] = 'wrong'">Not fine</UButton></span>
        </li>
      </ul>
      <label class="mt-3 block text-sm font-medium" for="check-note">Something else that is wrong</label><textarea id="check-note" v-model="remark" class="input mt-1.5 min-h-16" maxlength="1000" />
      <p v-if="Object.values(answers).includes('wrong') || remark.trim()" class="mt-3 text-sm text-warning">The office hears of this. Call them before you leave if it is not safe.</p>
      <UButton size="xl" block class="mt-5 min-h-13" :disabled="route.checkPoints.some((p) => !answers[p])" @click="saveCheck">Save the check</UButton>
    </ModalDialog>
    <ModalDialog v-if="removing" title="Remove this?" @close="removing = null">
      <p class="text-sm">{{ removing.title }} was not saved in the office. If you remove it, its photos and signature are gone too. Call the office first.</p>
      <div class="mt-5 grid gap-2"><UButton size="xl" block color="error" class="min-h-13" @click="forget(removing); removing = null">Remove it</UButton><UButton size="xl" block color="neutral" variant="outline" class="min-h-13" @click="removing = null">Keep it</UButton></div>
    </ModalDialog>
  </div>
</template>
