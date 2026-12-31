<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { signKinds, sizeText, type SignBox } from './documents'

/** Where somebody without an account reads a document and signs it. */
interface Paper { company: string; name: string; message: string | null; signer: string; state: string; request: string; may: boolean; fileName: string; look: 'PDF' | 'IMAGE' | 'NONE'; size: number; fingerprint: string; until: string; signedAs: string | null; at: string | null; others: { name: string; state: string; at: string | null }[]; locked: boolean; asks: Omit<SignBox, 'email'>[]; sealed: boolean }
const route = useRoute()
const router = useRouter()
const base = computed(() => `/api/open/sign/${encodeURIComponent(route.params.token as string)}`)
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['sign', base.value]), queryFn: () => get<Paper>(base.value), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.name}, ${d.company}` }, { immediate: true })
const wish = ref<{ name: string; agree: boolean; drawing: string | null; answers: Record<string, string> }>({ name: '', agree: false, drawing: null, answers: {} })
const asked = computed(() => data.value?.asks.filter((a) => a.kind === 'TEXT' || a.kind === 'TICK') ?? [])
const pages = computed(() => [...new Set(data.value?.asks.map((a) => a.page))])
const code = ref('')
const codeForm = useForm()
// The right code gives another address, and that one opens the document.
const enter = () => codeForm.submit(async () => { const { token } = await post<{ token: string }>(`${base.value}/code`, { code: code.value }); await router.replace(`/open/sign/${token}`) })
const form = useForm()
const refusal = useForm()
const refusing = ref(false)
const refused = ref(false)
const reason = ref('')
const sign = () => form.submit(async () => { await post(`${base.value}/sign`, wish.value); await client.invalidateQueries({ queryKey: ['sign', base.value] }) })
const decline = () => refusal.submit(async () => { await post(`${base.value}/decline`, { reason: reason.value }); refusing.value = false; refused.value = true })
const words: Record<string, string> = { WAITING: 'Asked later', ASKED: 'Not signed yet', SIGNED: 'Signed', DECLINED: 'Declined' }
const when = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(moment))
const day = (d: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'long' }).format(new Date(`${d}T00:00:00`))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="refused" class="panel p-6"><h1 class="text-lg font-semibold">You did not sign</h1><p class="mt-2 text-sm text-quiet">The company knows it now, with your reason. You can close this page.</p></div>
    <div v-else-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">The time may be over, or somebody declined. Ask the company.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header>
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.name }}</h1>
        <p v-if="data.message" class="mt-2 whitespace-pre-line break-words">{{ data.message }}</p>
      </header>
      <form v-if="data.locked" class="panel space-y-4 p-5" aria-label="Code" novalidate @submit.prevent="enter">
        <p class="text-sm">This document is for {{ data.signer }}. {{ data.company }} gave you a code, for example by phone. Enter it to open the document.</p>
        <TextField v-model="code" label="Code" required maxlength="30" autocomplete="one-time-code" :error="codeForm.fields.value.code" />
        <p v-if="codeForm.problem.value && !codeForm.fields.value.code" role="alert" class="text-sm text-bad">{{ codeForm.problem.value }}</p>
        <UButton type="submit" :loading="codeForm.busy.value">Open</UButton>
      </form>
      <template v-else>
      <section class="panel p-5" aria-label="Document">
        <div class="flex flex-wrap items-center justify-between gap-3"><p class="min-w-0 break-words"><span class="font-medium">{{ data.fileName }}</span> <span class="text-sm text-quiet">{{ sizeText(data.size) }}</span></p><UButton external :to="`${base}/file`" color="neutral" variant="outline" icon="i-lucide-download">Download</UButton></div>
        <iframe v-if="data.look === 'PDF'" :src="`${base}/preview`" :title="`Preview of ${data.fileName}`" class="mt-4 h-[60dvh] w-full rounded-lg border border-line bg-white" />
        <img v-else-if="data.look === 'IMAGE'" :src="`${base}/preview`" :alt="data.fileName" class="mx-auto mt-4 max-h-[60dvh] max-w-full object-contain" />
        <p class="mt-3 text-xs text-quiet">Fingerprint of this file (SHA-256): <span class="break-all">{{ data.fingerprint }}</span></p>
      </section>
      <section v-if="data.may && pages.length" class="panel space-y-4 p-5" aria-label="Where you sign">
        <div><h2 class="font-semibold">Where you sign</h2><p class="mt-1 text-sm text-quiet">What you enter below is put in the marked places once everybody signed.</p></div>
        <div v-for="p in pages" :key="p" class="relative border border-line bg-white">
          <img :src="`${base}/pages/${p}`" :alt="`Page ${p}`" class="block min-h-40 w-full" />
          <span v-for="a in data.asks.filter((x) => x.page === p)" :key="a.id" class="absolute overflow-hidden rounded border-2 border-brand bg-brand/15 px-1 text-xs leading-tight text-neutral-900" :style="{ left: `${a.x * 100}%`, top: `${a.y * 100}%`, width: `${a.width * 100}%`, height: `${a.height * 100}%` }">{{ a.label ?? signKinds[a.kind] }}</span>
        </div>
      </section>
      <form v-if="data.may" class="panel space-y-4 p-5" aria-label="Sign" novalidate @submit.prevent="sign">
        <p class="text-sm text-quiet">For {{ data.signer }}, until {{ day(data.until) }}. We keep your name, the time and your network address as proof.</p>
        <TextField v-model="wish.name" label="Your full name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" />
        <template v-for="a in asked" :key="a.id">
          <TextField v-if="a.kind === 'TEXT'" :model-value="wish.answers[a.id!] ?? ''" :label="a.label!" :required="a.needed" maxlength="300" :error="form.fields.value[`answers.${a.id}`]" @update:model-value="wish.answers[a.id!] = String($event ?? '')" />
          <div v-else><label class="flex items-start gap-2 text-sm"><input type="checkbox" class="mt-0.5" :checked="wish.answers[a.id!] === 'true'" @change="wish.answers[a.id!] = String(($event.target as HTMLInputElement).checked)" /><span>{{ a.label }}</span></label><p v-if="form.fields.value[`answers.${a.id}`]" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value[`answers.${a.id}`] }}</p></div>
        </template>
        <div v-if="data.asks.some((a) => a.kind === 'SIGNATURE')"><p class="mb-1.5 text-sm"><span class="font-medium">Signature</span> <span class="text-quiet">Draw it with a finger or the mouse. Without a drawing your name is written there.</span></p><SignaturePad v-model="wish.drawing" /><p v-if="form.fields.value.drawing" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.drawing }}</p></div>
        <div><label class="flex items-start gap-2 text-sm"><input v-model="wish.agree" type="checkbox" class="mt-0.5" /><span>I read this document and agree to it. My name here counts as my signature.</span></label><p v-if="form.fields.value.agree" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.agree }}</p></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap gap-2"><UButton type="submit" icon="i-lucide-pen-line" :loading="form.busy.value">Sign</UButton><UButton color="neutral" variant="outline" @click="refusing = true">I do not sign</UButton></div>
      </form>
      <p v-else-if="data.signedAs" class="panel flex items-center gap-2 p-5"><UIcon name="i-lucide-circle-check" class="size-5 shrink-0 text-success" /><span>You signed as {{ data.signedAs }} on {{ when(data.at!) }}.<template v-if="data.request === 'SIGNED'"> Everybody signed.</template></span></p>
      <p v-if="data.sealed"><UButton external :to="`${base}/sealed`" icon="i-lucide-file-check-2">Signed copy with history</UButton></p>
      <p v-else-if="data.request === 'SIGNED'" class="text-sm text-quiet">The copy with all signatures is being made. Open this page again in a minute.</p>
      <section v-if="data.others.length" class="panel p-5 text-sm" aria-label="Others who sign">
        <h2 class="font-semibold">Others who sign</h2>
        <ul class="mt-2 divide-y divide-line"><li v-for="(o, i) in data.others" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ o.name }}</span><span class="text-quiet">{{ words[o.state] }}{{ o.at ? `, ${when(o.at)}` : '' }}</span></li></ul>
      </section>
      </template>
    </template>
    <ModalDialog v-if="refusing" title="I do not sign" @close="refusing = false">
      <form class="space-y-4" novalidate @submit.prevent="decline">
        <FormField v-slot="x" label="Why not?" required :error="refusal.fields.value.reason"><textarea :id="x.id" v-model="reason" class="input min-h-24" maxlength="2000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="refusal.problem.value && !refusal.fields.value.reason" role="alert" class="text-sm text-bad">{{ refusal.problem.value }}</p>
        <UButton type="submit" :loading="refusal.busy.value">Tell them</UButton>
      </form>
    </ModalDialog>
  </main>
</template>
