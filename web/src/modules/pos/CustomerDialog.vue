<script setup lang="ts">
import { ref, watch } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { amount, ask, setCustomer } from './till'
import type { Customer } from './types'

const emit = defineEmits<{ close: [] }>()
const find = ref('')
const found = ref<Customer[] | null>(null)
const adding = ref(false)
const next = ref({ name: '', phone: '', email: '' })
const problem = ref('')
const form = useForm()
let turn = 0
watch(find, async (text) => {
  const mine = ++turn
  await new Promise((done) => setTimeout(done, 250))
  if (mine !== turn || text.trim().length < 2) return
  try {
    const list = await ask<Customer[]>('GET', `/api/pos/customers?find=${encodeURIComponent(text)}`)
    if (mine === turn) [found.value, problem.value] = [list, '']
  } catch (error) { problem.value = (error as Error).message }
})
async function choose(c: Customer) {
  await setCustomer(c)
  emit('close')
}
function startAdding() {
  adding.value = true
  if (/^[+\d\s-]+$/.test(find.value)) next.value.phone = find.value.trim()
  else next.value.name = find.value.trim()
}
const add = () => form.submit(async () => choose(await ask<Customer>('POST', '/api/pos/customers', { name: next.value.name, phone: next.value.phone || null, email: next.value.email || null })))
</script>

<template>
  <ModalDialog :title="adding ? 'New customer' : 'Customer'" @close="emit('close')">
    <form v-if="adding" class="space-y-4" novalidate @submit.prevent="add">
      <TextField v-model="next.name" label="Name" required autofocus autocomplete="off" :error="form.fields.value.name" />
      <TextField v-model="next.phone" label="Phone" type="tel" autocomplete="off" :error="form.fields.value.phone" />
      <TextField v-model="next.email" label="Email" type="email" autocomplete="off" :error="form.fields.value.email" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex gap-2"><UButton type="submit" size="lg" :loading="form.busy.value">Add</UButton><UButton color="neutral" variant="outline" size="lg" @click="adding = false">Back</UButton></div>
    </form>
    <template v-else>
      <TextField v-model="find" label="Name, phone or email" autofocus autocomplete="off" />
      <p v-if="problem" role="alert" class="mt-3 text-sm text-bad">{{ problem }}</p>
      <ul v-if="found" class="mt-3 max-h-72 divide-y divide-line overflow-y-auto">
        <li v-for="c in found" :key="c.id"><button type="button" class="flex min-h-12 w-full items-center justify-between gap-3 rounded-lg px-2 py-2 text-left text-sm hover:bg-raised" @click="choose(c)">
          <span class="min-w-0"><span class="block truncate font-medium">{{ c.name }}</span><span class="text-quiet">{{ c.phone ?? c.email }}</span></span>
          <span class="shrink-0 text-right text-quiet tabular-nums"><span v-if="Number(c.owed) > 0" class="block">owes {{ amount(c.owed) }}</span><span v-if="Number(c.credit) > 0" class="block">credit {{ amount(c.credit) }}</span><span v-if="c.points > 0" class="block">{{ c.points }} points</span></span>
        </button></li>
        <li v-if="!found.length" class="py-3 text-sm text-quiet">Nobody found.</li>
      </ul>
      <UButton class="mt-4" color="neutral" variant="outline" icon="i-lucide-user-plus" @click="startAdding">New customer</UButton>
    </template>
  </ModalDialog>
</template>
