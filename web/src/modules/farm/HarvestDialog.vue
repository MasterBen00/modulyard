<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { numberOf, type Bar } from './kit'

/** Brings a harvest into the stock as a batch of its own. */
const props = defineProps<{ bar: Bar }>()
const emit = defineEmits<{ close: []; done: [id: string] }>()
const form = useForm()
const v = ref({ day: today(), quantity: '', lost: '', grade: '', note: '', last: false })
async function save() {
  let id = ''
  const x = v.value
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(`/api/farm/plantings/${props.bar.id}/harvest`, { day: x.day || null, quantity: numberOf(x.quantity), lost: numberOf(x.lost), grade: x.grade.trim() || null, note: x.note.trim() || null, last: x.last })).id }))) return
  toast('The harvest is in the stock')
  emit('done', id)
}
</script>

<template>
  <ModalDialog :title="`Harvest: ${bar.title}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <TextField v-model="v.day" type="date" label="Harvested on" :error="form.fields.value.day" />
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.quantity" :label="`How much, ${bar.unit}`" required inputmode="decimal" :error="form.fields.value.quantity" /><TextField v-model="v.lost" :label="`Thrown away, ${bar.unit}`" inputmode="decimal" :error="form.fields.value.lost" /></div>
      <TextField v-model="v.grade" label="Quality" placeholder="First class" maxlength="100" :error="form.fields.value.grade" />
      <TextField v-model="v.note" label="Note" maxlength="500" />
      <label class="flex items-start gap-2"><input v-model="v.last" type="checkbox" class="mt-0.5"><span>This was the last of it<span class="block text-quiet">The planting is finished, and the field is free again.</span></span></label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Bring it in</UButton></div>
    </form>
  </ModalDialog>
</template>
