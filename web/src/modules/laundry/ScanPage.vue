<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import SelectField from './SelectField.vue'
import { API, decimal } from './kit'

interface Tag {
  piece: Rec; number: string; steps: string[]; missing: string[]
  history: { verb: string; detail: string | null; person: string | null; at: string }[]
}
const route = useRoute()
const input = ref('')
const result = ref<Tag | null>(null)
const form = useForm()
const edit = useForm()
const claim = useForm()
const reason = ref('')
const place = ref('')
const claimKind = ref('DAMAGE')
const claimReason = ref('')
const claimValue = ref('')
const progress = computed(() => Number(result.value?.piece.values.progress))
const next = computed(() => result.value?.steps[progress.value])
const p = computed(() => result.value?.piece.values)
async function find() {
  result.value = null
  await form.submit(async () => { result.value = await get<Tag>(API + '/tags?tag=' + encodeURIComponent(input.value.trim())) })
  edit.problem.value = ''
  claim.problem.value = ''
}
watch(() => route.query.tag, (q) => { if (typeof q === 'string') { input.value = q; void find() } }, { immediate: true })
async function scan(action: string) {
  if (!(await edit.submit(async () => { result.value = await post<Tag>(API + '/scan', { tag: p.value?.tag, action, progress: progress.value, reason: reason.value, place: place.value }) }))) return
  reason.value = ''
  place.value = ''
}
async function openClaim() {
  if (!(await claim.submit(() => post(API + '/claims', { tag: p.value?.tag, kind: claimKind.value, reason: claimReason.value, value: decimal(claimValue.value) })))) return
  claimReason.value = ''
  toast('Claim opened')
}
</script>

<template>
  <PageHeader title="Scan laundry">
    <UButton v-if="can('laundry.floor.work')" to="/laundry/load" color="neutral" variant="outline" icon="i-lucide-washing-machine">Start a load</UButton>
  </PageHeader>
  <div class="max-w-2xl space-y-4">
    <form class="panel flex flex-wrap items-end gap-3 p-4" novalidate @submit.prevent="find">
      <div class="min-w-0 flex-1"><TextField v-model="input" label="Tag number" placeholder="Scan or type a tag" autocomplete="off" :error="form.fields.value.tag" /></div>
      <UButton type="submit" :loading="form.busy.value">Find tag</UButton>
      <p v-if="form.problem.value && !form.fields.value.tag" class="basis-full text-bad" role="alert">{{ form.problem.value }}</p>
    </form>
    <section v-if="result && p" class="panel space-y-3 p-4" aria-label="Tagged piece">
      <h2 class="break-words font-semibold">{{ p.tag }} · {{ p.name }}</h2>
      <p class="text-sm text-quiet">{{ p.colour }} {{ p.brand }}</p>
      <p class="text-sm"><span class="font-medium">{{ p.handedOut ? 'Handed out' : p.writtenOff ? 'Written off' : p.missing ? 'Missing' : p.step }}</span><template v-if="p.place"> · {{ p.place }}</template></p>
      <p v-if="p.stains || p.damage" class="break-words text-sm">{{ p.stains }} {{ p.damage }}</p>
      <p v-if="p.noTumble || p.noBleach || p.maxHeat != null" class="text-sm text-warning">
        {{ [p.noTumble ? 'Do not tumble' : '', p.noBleach ? 'Do not bleach' : '', p.maxHeat != null ? 'At most ' + p.maxHeat + ' °C' : ''].filter(Boolean).join(' · ') }}
      </p>
      <p v-if="Array.isArray(p.noChemicals) && p.noChemicals.length" class="break-words text-sm text-warning">Avoid {{ p.noChemicals.join(', ') }}</p>
      <p v-if="result.missing.length" class="break-words text-sm text-bad">Missing from this order: {{ result.missing.join(', ') }}</p>
      <div v-if="!p.handedOut && !p.writtenOff && can('laundry.floor.work')" class="space-y-3">
        <UButton v-if="next && !p.missing" :loading="edit.busy.value" @click="scan('NEXT')">Mark {{ next }}</UButton>
        <form v-if="!next && !p.missing" class="grid items-end gap-2 sm:grid-cols-[1fr_auto]" novalidate @submit.prevent="scan('PLACE')">
          <TextField v-model="place" label="Rail or shelf" maxlength="60" :error="edit.fields.value.place" />
          <UButton type="submit" color="neutral" variant="outline" :disabled="edit.busy.value">Put away</UButton>
        </form>
        <details class="rounded-md border border-line p-3 text-sm"><summary class="cursor-pointer">Rewash or report a missing piece</summary>
          <div class="mt-3 space-y-2">
            <TextField v-model="reason" label="Reason for the change" :error="edit.fields.value.reason" />
            <div class="flex flex-wrap gap-2">
              <UButton v-if="!p.missing" color="neutral" variant="outline" :disabled="edit.busy.value" @click="scan('REWASH')">Send for rewash</UButton>
              <UButton color="neutral" variant="outline" :disabled="edit.busy.value" @click="scan(p.missing ? 'FOUND' : 'MISSING')">{{ p.missing ? 'Mark found' : 'Mark missing' }}</UButton>
            </div>
          </div>
        </details>
      </div>
      <form v-if="p.handedOut && can('laundry.counter.work')" class="space-y-2" novalidate @submit.prevent="scan('RETURN')">
        <TextField v-model="reason" label="Why it came back" :error="edit.fields.value.reason" />
        <UButton type="submit" :loading="edit.busy.value">Take back for work</UButton>
      </form>
      <p v-if="edit.problem.value && !Object.keys(edit.fields.value).length" role="alert" class="text-sm text-bad">{{ edit.problem.value }}</p>
      <details v-if="can('laundry.counter.work')" class="rounded-md border border-line p-3"><summary class="cursor-pointer text-sm">Open a claim</summary>
        <form class="mt-3 space-y-3" novalidate @submit.prevent="openClaim">
          <SelectField v-model="claimKind" label="Claim type" :error="claim.fields.value.kind" :options="[{ value: 'DAMAGE', label: 'Damage' }, { value: 'LOSS', label: 'Loss' }]" />
          <TextField v-model="claimReason" label="What happened" :error="claim.fields.value.reason" />
          <TextField v-model="claimValue" label="Claimed value" help="Leave empty to use the declared value." inputmode="decimal" :error="claim.fields.value.value" />
          <p v-if="claim.problem.value && !claim.fields.value.reason && !claim.fields.value.kind && !claim.fields.value.value" role="alert" class="text-sm text-bad">{{ claim.fields.value.tag || claim.problem.value }}</p>
          <UButton type="submit" :loading="claim.busy.value">Save claim</UButton>
        </form>
      </details>
      <details class="rounded-md border border-line p-3 text-sm" open><summary class="cursor-pointer">Piece history</summary>
        <ul class="mt-2 space-y-2"><li v-for="(h, i) in result.history" :key="i" class="break-words"><b>{{ h.verb }}</b><template v-if="h.detail"> · {{ h.detail }}</template><p class="text-quiet">{{ h.person || 'System' }} · {{ formatMoment(h.at) }}</p></li></ul>
      </details>
    </section>
  </div>
</template>
