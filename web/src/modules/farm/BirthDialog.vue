<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { many, numberOf } from './kit'

/** A birth: each young animal gets a card of its own, in the group of its mother. */
const props = defineProps<{ animal: string; title: string }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
let keys = 0
const one = () => ({ key: keys++, tag: '', name: '', sex: 'FEMALE' })
const young = ref([one()])
const v = ref({ day: today(), dead: '', text: '' })
async function save() {
  if (!(await form.submit(() => post(`/api/farm/animals/${props.animal}/birth`, { day: v.value.day || null, young: young.value.map((y) => ({ tag: y.tag.trim(), name: y.name.trim() || null, sex: y.sex })), dead: numberOf(v.value.dead) ?? 0, text: v.value.text.trim() || null })))) return
  toast(young.value.length ? `${many(young.value.length, 'young animal')} added` : 'Written down')
  emit('done')
}
</script>

<template>
  <ModalDialog :title="`Birth: ${title}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.day" type="date" label="Born on" :error="form.fields.value.day" /><TextField v-model="v.dead" label="Born dead" inputmode="numeric" :error="form.fields.value.dead" /></div>
      <div v-for="(y, i) in young" :key="y.key" role="group" :aria-label="`Young animal ${i + 1}`" class="space-y-3 rounded-md border border-line p-3"><div class="grid grid-cols-2 gap-3"><TextField v-model="y.tag" label="Ear tag" required maxlength="60" :error="form.fields.value[`young.${i}.tag`]" /><FormField v-slot="x" label="Sex"><select :id="x.id" v-model="y.sex" class="input"><option value="FEMALE">Female</option><option value="MALE">Male</option></select></FormField></div><TextField v-model="y.name" label="Name" maxlength="100" /><button type="button" class="link" @click="young.splice(i, 1)">Take it out</button></div>
      <UButton type="button" color="neutral" variant="outline" icon="i-lucide-plus" @click="young.push(one())">One more</UButton>
      <TextField v-model="v.text" label="Note" maxlength="500" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
