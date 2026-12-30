<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { GONE, numberOf } from './kit'

/** An animal goes, or some of a counted group. Its card stays, so that you can look it up. */
const props = defineProps<{ path: string; title: string; counted: boolean }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const v = ref({ state: 'SOLD', day: today(), heads: '1', contact: null as string | null, price: '', why: '', item: null as string | null, quantity: '' })
async function save() {
  const x = v.value
  const sold = x.state === 'SOLD'
  const meat = x.state === 'SLAUGHTERED' && x.item
  if (!(await form.submit(() => post(props.path, { state: x.state, day: x.day || null, heads: props.counted ? numberOf(x.heads) : null, contact: sold ? x.contact : null, price: sold && !props.counted ? numberOf(x.price) : null, why: x.why.trim() || null, item: meat ? x.item : null, quantity: meat ? numberOf(x.quantity) : null })))) return
  toast('Written down')
  emit('done')
}
</script>

<template>
  <ModalDialog :title="title" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-3"><FormField v-slot="x" label="What happened" :error="form.fields.value.state"><select :id="x.id" v-model="v.state" class="input"><option v-for="(name, key) in GONE" :key="key" :value="key">{{ name }}</option></select></FormField><TextField v-model="v.day" type="date" label="On" :error="form.fields.value.day" /></div>
      <TextField v-if="counted" v-model="v.heads" label="How many" inputmode="numeric" :error="form.fields.value.heads" />
      <template v-if="v.state === 'SOLD' && !counted"><FormField v-slot="x" label="Sold to" :error="form.fields.value.contact"><LinkInput v-bind="x" v-model="v.contact" link-to="contacts.contact" /></FormField><TextField v-model="v.price" label="Price" inputmode="decimal" help="For your own list. Write the invoice under Accounting or Sales." :error="form.fields.value.price" /></template>
      <template v-if="v.state === 'SLAUGHTERED'"><FormField v-slot="x" label="Meat that goes into the stock" :error="form.fields.value.item"><LinkInput v-bind="x" v-model="v.item" link-to="catalogue.item" /></FormField><TextField v-if="v.item" v-model="v.quantity" label="How much" inputmode="decimal" :error="form.fields.value.quantity" /></template>
      <TextField v-model="v.why" label="Why" maxlength="300" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
