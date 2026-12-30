<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import type { One } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ record: One['record'] }>()
const client = useQueryClient()
const form = useForm()
const date = ref('')
watch(() => props.record.values.expectedOn, (value) => { date.value = String(value ?? '') }, { immediate: true })

async function save() {
  if (!(await form.submit(() => post(`/api/inventory/transfers/${props.record.id}/expected`, { version: props.record.version, expectedOn: date.value })))) return
  toast('Expected arrival updated')
  await client.invalidateQueries({ queryKey: ['list'] })
  await client.invalidateQueries({ queryKey: ['record'] })
}
</script>

<template>
  <section v-if="record.values.state === 'SENT' && can('inventory.transfer.edit')" class="panel p-4 text-sm" aria-label="Transfer arrival">
    <form class="space-y-3" @submit.prevent="save">
      <FormField v-slot="x" label="Expected arrival" :error="form.fields.value.expectedOn">
        <input :id="x.id" v-model="date" class="input w-full" type="date" :min="String(record.values.date)" required />
      </FormField>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value" :disabled="!date || date === record.values.expectedOn">Update arrival</UButton>
    </form>
  </section>
</template>
