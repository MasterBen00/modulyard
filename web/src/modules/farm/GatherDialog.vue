<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { numberOf, type Group } from './kit'

/** Milk, eggs and more of one day. After a treatment the server asks what was kept apart. */
const props = defineProps<{ group: Group }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const v = ref({ day: today(), quantity: '', thrown: '', note: '', apart: false })
async function save() {
  const x = v.value
  if (!(await form.submit(() => post(`/api/farm/herds/${props.group.id}/gather`, { day: x.day || null, quantity: numberOf(x.quantity), thrown: numberOf(x.thrown), note: x.note.trim() || null, apart: x.apart })))) return
  toast('It is in the stock')
  emit('done')
}
</script>

<template>
  <ModalDialog :title="`${group.itemName}: ${group.name}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="group.milkFrom" class="rounded bg-error/10 p-3">Throw it away until {{ formatDate(group.milkFrom) }}. {{ group.waitReason }}</p>
      <TextField v-model="v.day" type="date" label="Day" :error="form.fields.value.day" />
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.quantity" :label="`Into the stock, ${group.unit}`" inputmode="decimal" :error="form.fields.value.quantity" /><TextField v-model="v.thrown" :label="`Thrown away, ${group.unit}`" inputmode="decimal" :error="form.fields.value.thrown" /></div>
      <div v-if="group.apart.length || form.fields.value.apart"><label class="flex items-start gap-2"><input v-model="v.apart" type="checkbox" class="mt-0.5"><span>What these animals gave is not in it: {{ group.apart.join(', ') }}</span></label><p v-if="form.fields.value.apart" class="mt-1 text-bad">{{ form.fields.value.apart }}</p></div>
      <TextField v-model="v.note" label="Note" maxlength="500" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
