<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, put } from '../../../core/api'
import FindBox from '../../../core/ui/FindBox.vue'
import { matches } from '../../../core/ui/find'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { toast } from '../../../core/ui/toast'

interface Look { prefix: string; digits: number; yearly: boolean; byBranch: boolean }
interface Series { kind: string; title: string; look: Look }
const client = useQueryClient()
const form = useForm()
const { data, error } = useQuery({ queryKey: ['numbers'], queryFn: () => get<Series[]>('/api/number-series') })
const typed = ref('')
const editing = ref<Series | null>(null)
const digits = computed({ get: () => String(editing.value!.look.digits), set: (v) => { editing.value!.look.digits = Number(v) || 0 } })
const example = (l: Look) => [l.prefix || '…', l.byBranch ? 'BRANCH' : '', l.yearly ? new Date().getFullYear() : '', '1'.padStart(Math.min(Math.max(l.digits, 1), 9), '0')].filter(Boolean).join('-')
async function save() {
  const { kind, look } = editing.value!
  if (!(await form.submit(() => put(`/api/number-series/${kind}`, look)))) return
  editing.value = null
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['numbers'] })
}
</script>

<template>
  <PageHeader title="Document numbers" note="How new documents are numbered. Numbers follow each other without gaps, and documents that have one keep it." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-hash" title="Nothing is numbered yet" description="Modules such as accounting add their documents here." class="max-w-3xl" />
  <template v-else>
  <FindBox v-model="typed" label="Search documents" />
  <div class="panel max-w-3xl overflow-x-auto">
    <table class="table stack">
      <thead><tr><th>Document</th><th>Looks like</th><th><span class="sr-only">Change</span></th></tr></thead>
      <tbody><tr v-for="s in data?.filter((x) => matches(typed, x.title, x.look.prefix))" :key="s.kind"><td class="font-medium">{{ s.title }}</td><td class="tabular-nums whitespace-nowrap" data-label="Looks like">{{ example(s.look) }}</td>
        <td class="text-right"><UButton color="neutral" variant="outline" :aria-label="`Change ${s.title}`" @click="editing = JSON.parse(JSON.stringify(s))">Change</UButton></td></tr></tbody>
    </table>
  </div>
  </template>
  <ModalDialog v-if="editing" :title="editing.title" @close="editing = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <TextField v-model="editing.look.prefix" label="Starts with" maxlength="8" :error="form.fields.value.prefix" />
      <TextField v-model="digits" label="Digits" inputmode="numeric" :error="form.fields.value.digits" />
      <label class="flex items-center gap-2.5 text-sm"><input v-model="editing.look.yearly" type="checkbox" class="size-5" />Start again each financial year</label>
      <label class="flex items-center gap-2.5 text-sm"><input v-model="editing.look.byBranch" type="checkbox" class="size-5" />Count each branch apart, using the branch's code</label>
      <p class="text-sm text-quiet">Example: <span class="font-medium text-ink">{{ example(editing.look) }}</span></p>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
