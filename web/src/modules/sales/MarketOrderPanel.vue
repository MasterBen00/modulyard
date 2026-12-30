<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** The marketplace hears about a parcel by itself. This is for one that went another way. */
const props = defineProps<{ record: Rec }>()
const client = useQueryClient()
const open = ref(false)
const v = ref({ courier: String(props.record.values.courier ?? ''), number: String(props.record.values.tracking ?? '') })
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(`/api/sales/marketplace/${props.record.id}/sent`, { courier: v.value.courier.trim() || null, number: v.value.number.trim() || null })))) return
  open.value = false
  toast('The marketplace is told now')
  for (const k of ['record', 'list', 'marketplace']) await client.invalidateQueries({ queryKey: [k] })
}
</script>

<template>
  <section v-if="record.values.state === 'PLACED' && can('sales.order.edit')" class="panel space-y-3 p-4 text-sm" aria-label="Sending"><h2 class="font-semibold">Sending</h2><p class="text-quiet">When the delivery is done and has a parcel number, the marketplace hears it by itself.</p><UButton size="sm" color="neutral" variant="outline" @click="open = true">Say it was sent</UButton>
    <ModalDialog v-if="open" title="Say it was sent" @close="open = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="send"><TextField v-model="v.courier" label="Courier" maxlength="100" :error="form.fields.value.courier" /><TextField v-model="v.number" label="Parcel number" maxlength="100" help="Leave both empty when there is none." :error="form.fields.value.number" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end gap-2"><UButton color="neutral" variant="ghost" @click="open = false">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Tell them</UButton></div></form></ModalDialog></section>
</template>
