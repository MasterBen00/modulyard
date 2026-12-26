<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, formatNumber, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { can } from '../../core/session'
import { newWith } from '../../core/records/types'
import { api, useRefresh } from './documents'

interface Shared { id: string; label: string; person: string; madeAt: string; endsAt: string; stopped: boolean; works: boolean; password: boolean; visits: number; lastAt: string | null; mostDownloads: number | null; downloads: number; marked: boolean }

const props = defineProps<{ id: string; name?: string; archived?: boolean }>()
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['documents', 'shared', props.id]), queryFn: () => get<Shared[]>(`${api}/${props.id}/shared`) })

const soon = () => { const day = new Date(`${today()}T00:00:00Z`); day.setUTCDate(day.getUTCDate() + 14); return day.toISOString().slice(0, 10) }
const form = useForm()
const sharing = ref(false)
const nothing = () => ({ label: '', endsOn: soon(), password: '', downloads: '', marked: false })
const wish = ref(nothing())
const address = ref('')
function start() {
  wish.value = nothing()
  address.value = ''
  sharing.value = true
}
const make = () => form.submit(async () => {
  address.value = (await post<{ url: string }>(`${api}/${props.id}/shared`, { label: wish.value.label, endsOn: wish.value.endsOn, password: wish.value.password || null, marked: wish.value.marked, mostDownloads: String(wish.value.downloads).trim() === '' ? null : Number(wish.value.downloads) })).url
  await refresh()
})
const copy = () => attempt(() => navigator.clipboard.writeText(address.value), 'Copied')
async function stop(link: Shared) {
  if (await attempt(() => post(`${api}/shared/${link.id}/stop`), 'The link no longer works')) await refresh()
}

const looking = ref<Shared | null>(null)
const visits = useQuery({ queryKey: computed(() => ['documents', 'visits', looking.value?.id]), queryFn: () => get<{ what: string; address: string; at: string }[]>(`${api}/shared/${looking.value!.id}/visits`), enabled: computed(() => !!looking.value), staleTime: 0 })
const words: Record<string, string> = { OPENED: 'Opened', DOWNLOADED: 'Downloaded', WRONG_PASSWORD: 'Wrong password' }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Shared links">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Shared links</h2><UButton v-if="!archived" size="sm" color="neutral" variant="outline" @click="start">Share by link</UButton></div>
    <p v-if="!archived && name && can('documents.signing.create')" class="mb-2"><RouterLink :to="newWith('documents.signing', { name, documentId: id }, { documentId: name })" class="link">Ask people to sign it</RouterLink></p>
    <USkeleton v-if="!data" class="h-8" aria-label="Loading" />
    <p v-else-if="!data.length" class="text-quiet">Send this document to somebody without an account. You choose when the link ends.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="l in data" :key="l.id" class="py-2">
        <p class="flex items-center justify-between gap-2"><span class="min-w-0 truncate font-medium">{{ l.label }}</span><UBadge :color="l.works ? 'success' : 'neutral'" variant="subtle" class="shrink-0 rounded-full">{{ l.works ? 'Works' : l.stopped ? 'Stopped' : 'Ended' }}</UBadge></p>
        <p class="text-quiet">Until {{ formatMoment(l.endsAt) }}{{ l.password ? ', with a password' : '' }}{{ l.marked ? ', marked' : '' }}{{ l.mostDownloads === 0 ? ', only to look at' : l.mostDownloads ? `, ${l.downloads} of ${l.mostDownloads} downloads used` : '' }}. By {{ l.person }}.</p>
        <p class="mt-1 flex flex-wrap items-center gap-x-3"><button type="button" class="link" @click="looking = l">{{ l.visits === 1 ? '1 visit' : `${formatNumber(l.visits)} visits` }}<span class="sr-only"> with the link for {{ l.label }}</span></button><button v-if="l.works" type="button" class="font-medium text-bad hover:underline" @click="stop(l)">Stop<span class="sr-only"> the link for {{ l.label }}</span></button></p>
      </li>
    </ul>

    <ModalDialog v-if="sharing" title="Share by link" @close="sharing = false">
      <div v-if="address" class="space-y-4 text-sm">
        <p>Copy the address now. It is not shown again.</p>
        <div class="flex gap-2"><input class="input min-w-0" readonly :value="address" aria-label="Address to share" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
        <p v-if="wish.password" class="text-quiet">Send the password another way, for example by phone.</p>
      </div>
      <form v-else class="space-y-4" novalidate @submit.prevent="make">
        <TextField v-model="wish.label" label="Who is it for?" required maxlength="200" :help="wish.marked ? 'This name is written on every page.' : 'Only you and your colleagues see this.'" :error="form.fields.value.label" />
        <FormField v-slot="x" label="Works until the end of" required :error="form.fields.value.endsOn"><input :id="x.id" v-model="wish.endsOn" type="date" class="input" :min="today()" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <TextField v-model="wish.password" label="Password" type="password" autocomplete="new-password" maxlength="200" help="Leave it empty if the link alone is enough." :error="form.fields.value.password" />
        <TextField v-model="wish.downloads" label="Most downloads" type="number" min="0" max="1000" help="Empty for no limit, 0 for only looking. Somebody can still take a picture of the screen." :error="form.fields.value.mostDownloads" />
        <div><label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="wish.marked" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Write the name and the day on every page</span><span class="block text-quiet">So a copy shows who it was for.</span></span></label><p v-if="form.fields.value.marked" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.marked }}</p></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make link</UButton>
      </form>
    </ModalDialog>

    <ModalDialog v-if="looking" :title="`Visits: ${looking.label}`" @close="looking = null">
      <USkeleton v-if="!visits.data.value" class="h-20" aria-label="Loading" />
      <p v-else-if="!visits.data.value.length" class="text-sm text-quiet">Nobody used this link yet.</p>
      <ul v-else class="max-h-[60dvh] divide-y divide-line overflow-y-auto text-sm" aria-label="Visits"><li v-for="(v, i) in visits.data.value" :key="i" class="flex flex-wrap justify-between gap-x-3 py-2"><span :class="v.what === 'WRONG_PASSWORD' && 'text-bad'">{{ words[v.what] }}</span><span class="text-quiet">{{ formatMoment(v.at) }}, from {{ v.address }}</span></li></ul>
    </ModalDialog>
  </section>
</template>
