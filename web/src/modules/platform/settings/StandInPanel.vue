<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive, watch } from 'vue'
import { get, put } from '../../../core/api'
import LinkInput from '../../../core/records/LinkInput.vue'
import FormField from '../../../core/ui/FormField.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { toast } from '../../../core/ui/toast'

interface StandIn { personId: string | null; person: string | null; from: string | null; until: string | null }
const { data, refetch } = useQuery({ queryKey: ['stand-in'], queryFn: () => get<StandIn>('/api/my-stand-in') })
const form = reactive({ personId: null as string | null, from: '', until: '' })
watch(data, (d) => { if (d) Object.assign(form, { personId: d.personId, from: d.from ?? '', until: d.until ?? '' }) }, { immediate: true })
const { busy, problem, fields, submit } = useForm()
async function save(personId: string | null) {
  if (!(await submit(() => put('/api/my-stand-in', { personId, from: form.from || null, until: form.until || null })))) return
  toast(personId ? 'Saved' : 'Nobody decides for you any more')
  await refetch()
}
</script>

<template>
  <section class="panel p-5" aria-labelledby="away">
    <h2 id="away" class="mb-2 font-semibold">When you are away</h2>
    <form class="space-y-4" novalidate @submit.prevent="save(form.personId)">
      <p class="text-sm text-quiet">Somebody else gets your approvals between these days. You can still decide yourself.</p>
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <FormField v-slot="f" label="Who decides for you" :error="fields.personId"><LinkInput :id="f.id" v-model="form.personId" link-to="platform.member" :label="data?.person ?? undefined" /></FormField>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="form.from" type="date" label="From" :error="fields.from" /><TextField v-model="form.until" type="date" label="Until" :error="fields.until" /></div>
      <div class="flex gap-2"><UButton type="submit" color="neutral" variant="outline" :disabled="busy || !form.personId">Save</UButton><UButton v-if="data?.personId" color="error" variant="ghost" :disabled="busy" @click="save(null)">Stop</UButton></div>
    </form>
  </section>
</template>
