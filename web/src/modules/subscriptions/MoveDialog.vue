<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { API, useRefresh } from './shared'

interface Mover { id: string; number: string; customer: string; version: number; quantity: number; from: string; before: string; after: string }
const PAGE = 50
const props = defineProps<{ record: Rec }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const typed = ref('')
const search = ref('')
const page = ref(0)
let timer = 0
watch(typed, (text) => { clearTimeout(timer); timer = window.setTimeout(() => { search.value = text; page.value = 0 }, 250) })
const { data, error } = useQuery({ queryKey: computed(() => ['subscriptions', 'movers', props.record.id, search.value, page.value]), queryFn: () => get<{ rows: Mover[]; total: number }>(`${API}/prices/${props.record.id}/customers?search=${encodeURIComponent(search.value)}&page=${page.value}`), placeholderData: keepPreviousData })
const chosen = ref(new Set<string>())
const all = computed(() => !!data.value?.rows.length && data.value.rows.every((r) => chosen.value.has(r.id)))
function toggle(ids: string[], on: boolean) {
  const next = new Set(chosen.value)
  for (const id of ids) if (on) next.add(id); else next.delete(id)
  chosen.value = next
}
async function move() {
  if (!(await form.submit(() => post(`${API}/prices/${props.record.id}/move`, { ids: [...chosen.value] })))) return
  toast(chosen.value.size === 1 ? '1 customer moved' : `${chosen.value.size} customers moved`)
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Move to ${record.values.name}`" wide @close="emit('close')">
    <div class="space-y-4">
      <p class="text-sm text-quiet">The new price counts from the next period of each one. They get an email about it. Amounts are for one full period, without usage, tax and coupons.</p>
      <input v-model="typed" class="input" type="search" placeholder="Find a customer or number" aria-label="Find a customer or number" />
      <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
      <USkeleton v-else-if="!data" class="h-40 w-full" aria-label="Loading" />
      <p v-else-if="!data.rows.length" class="text-sm">{{ search ? 'Nobody matches this.' : 'Everyone with this plan has this price already.' }}</p>
      <template v-else>
        <div class="max-h-[45dvh] overflow-auto rounded-lg border border-line">
          <label class="flex items-center gap-3 border-b border-line bg-raised/50 px-3 py-2 text-sm font-medium"><input type="checkbox" :checked="all" @change="toggle(data.rows.map((r) => r.id), !all)" />Choose all shown here</label>
          <label v-for="r in data.rows" :key="r.id" class="flex items-start gap-3 border-b border-line px-3 py-2 text-sm last:border-0">
            <input type="checkbox" class="mt-0.5" :checked="chosen.has(r.id)" @change="toggle([r.id], !chosen.has(r.id))" />
            <span class="min-w-0 flex-1 break-words">{{ r.customer }}<span class="block text-quiet">{{ r.number }}, version {{ r.version }}, from {{ formatDate(r.from) }}</span></span>
            <span class="shrink-0 text-right tabular-nums">{{ formatMoney(r.after) }}<span class="block text-quiet">was {{ formatMoney(r.before) }}</span></span>
          </label>
        </div>
        <div v-if="data.total > PAGE" class="flex items-center justify-between gap-3 text-sm"><span class="text-quiet">{{ page * PAGE + 1 }} to {{ Math.min((page + 1) * PAGE, data.total) }} of {{ data.total }}</span><span class="flex gap-2"><UButton color="neutral" variant="outline" size="sm" :disabled="!page" @click="page--">Back</UButton><UButton color="neutral" variant="outline" size="sm" :disabled="(page + 1) * PAGE >= data.total" @click="page++">Next</UButton></span></div>
      </template>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton :disabled="!chosen.size" :loading="form.busy.value" @click="move">{{ chosen.size === 1 ? 'Move 1 customer' : `Move ${chosen.size} customers` }}</UButton>
    </div>
  </ModalDialog>
</template>
