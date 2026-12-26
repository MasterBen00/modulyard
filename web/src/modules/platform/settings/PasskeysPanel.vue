<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post, remove } from '../../../core/api'
import { formatDate, formatMoment } from '../../../core/format'
import { makePasskey, passkeysWork } from '../../../core/passkeys'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'

interface Passkey { id: string; name: string; createdAt: string; lastUsedAt: string | null }
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['passkeys'], queryFn: () => get<Passkey[]>('/api/account/passkeys') })
const form = useForm()
const name = ref('')
const password = ref('')
async function add() {
  let added = false
  await form.submit(async () => {
    const answer = await makePasskey(await post('/api/account/passkeys/start', { password: password.value }))
    if (!answer) return
    client.setQueryData(['passkeys'], await post<Passkey[]>('/api/account/passkeys', { name: name.value, answer }))
    added = true
  })
  if (!added) return
  name.value = password.value = ''
  toast('Passkey added')
}
const stop = async (p: Passkey) => { await attempt(() => remove(`/api/account/passkeys/${p.id}`), 'Passkey removed'); await client.invalidateQueries({ queryKey: ['passkeys'] }) }
</script>

<template>
  <section class="panel space-y-4 p-5" aria-label="Passkeys">
    <h2 class="font-semibold">Passkeys</h2>
    <p class="text-sm">Sign in with your finger, your face or the PIN of your device. No password and no code is needed.</p>
    <ul v-if="data?.length" class="divide-y divide-line text-sm"><li v-for="p in data" :key="p.id" class="flex items-center justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ p.name }}<span class="block text-quiet">{{ p.lastUsedAt ? `Last used ${formatMoment(p.lastUsedAt)}` : `Added ${formatDate(p.createdAt)}` }}</span></span><UButton color="neutral" variant="ghost" :aria-label="`Remove ${p.name}`" @click="stop(p)">Remove</UButton></li></ul>
    <p v-if="!passkeysWork()" class="text-sm text-quiet">This browser cannot make passkeys, or this address is not safe (https).</p>
    <form v-else class="space-y-4" novalidate @submit.prevent="add">
      <TextField v-model="name" label="Name for this one" placeholder="Such as My phone" maxlength="100" :error="form.fields.value.name" />
      <TextField v-model="password" label="Your password" type="password" autocomplete="current-password" :error="form.fields.value.password" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" color="neutral" variant="outline" icon="i-lucide-fingerprint" :loading="form.busy.value" :disabled="!password">Add a passkey</UButton>
    </form>
  </section>
</template>
