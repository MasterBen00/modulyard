<script setup lang="ts">
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { conditions, orNull, useRefresh, type Holding } from './kit'
import SignaturePad from '../../core/ui/SignaturePad.vue'

const props = defineProps<{ asset: string; name: string; holding: Holding; back: boolean }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const who = ref<'member' | 'contact' | 'nobody'>(props.back ? 'nobody' : 'member')
const holder = ref<string | null>(null)
const signer = ref('')
const place = ref<string | null>(props.holding.placeId)
const placeName = ref(props.holding.now?.place ?? '')
const until = ref('')
const condition = ref('')
const note = ref('')
const signature = ref<string | null>(null)
watch(who, () => { holder.value = null })
async function save() {
  const given = who.value !== 'nobody'
  const ok = await form.submit(() => post(`/api/assets/${props.asset}/hand-over`, {
    from: props.holding.now?.id, holderId: who.value === 'member' ? holder.value : null, holderContactId: who.value === 'contact' ? holder.value : null, placeId: place.value,
    dueBackOn: given ? orNull(until.value) : null, condition: orNull(condition.value), note: orNull(note.value), signedBy: orNull(signer.value), signature: signature.value && `data:image/png;base64,${signature.value}`,
  }))
  if (!ok) return
  toast(props.back ? 'Taken back' : given ? 'Handed over' : 'Moved')
  await refresh()
  emit('close')
}
function check() {
  if (who.value !== 'nobody' && !holder.value) form.fields.value = { [who.value === 'member' ? 'holderId' : 'holderContactId']: 'Choose who gets it.' }
  else void save()
}
</script>

<template>
  <ModalDialog :title="back ? `Take back ${name}` : `Hand over ${name}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="check">
      <fieldset v-if="!back">
        <legend class="mb-1.5 text-sm font-medium">Who gets it</legend>
        <div class="grid grid-cols-3 overflow-hidden rounded-lg border border-line text-sm">
          <label v-for="[key, title] in ([['member', 'Our people'], ['contact', 'A contact'], ['nobody', 'Only move it']] as const)" :key="key" class="cursor-pointer border-l border-line px-1 py-2 text-center first:border-l-0 has-checked:bg-brand/10 has-checked:font-medium has-checked:text-brand has-focus-visible:outline-2"><input v-model="who" type="radio" name="who" :value="key" class="sr-only" />{{ title }}</label>
        </div>
      </fieldset>
      <FormField v-if="who === 'member'" v-slot="x" label="Person" :error="form.fields.value.holderId"><LinkInput :id="x.id" key="member" v-model="holder" link-to="platform.member" :invalid="x.invalid" :describedby="x.describedby" @picked="signer = $event?.label ?? ''" /></FormField>
      <FormField v-if="who === 'contact'" v-slot="x" label="Contact" :error="form.fields.value.holderContactId"><LinkInput :id="x.id" key="contact" v-model="holder" link-to="contacts.contact" :invalid="x.invalid" :describedby="x.describedby" @picked="signer = $event?.label ?? ''" /></FormField>
      <FormField v-slot="x" :label="who === 'nobody' ? 'Where it is now' : 'Place, if it stays at one'" :error="form.fields.value.placeId"><LinkInput :id="x.id" v-model="place" link-to="assets.place" :label="placeName" :invalid="x.invalid" :describedby="x.describedby" @picked="placeName = $event?.label ?? ''" /></FormField>
      <div class="grid gap-4 sm:grid-cols-2">
        <TextField v-if="who !== 'nobody'" v-model="until" label="Expected back on" type="date" :min="today()" :error="form.fields.value.dueBackOn" />
        <FormField v-slot="x" label="Condition" :error="form.fields.value.condition"><select :id="x.id" v-model="condition" class="input"><option value="">As before</option><option v-for="(title, key) in conditions" :key="key" :value="key">{{ title }}</option></select></FormField>
      </div>
      <FormField v-slot="x" label="Note"><textarea :id="x.id" v-model="note" class="input min-h-16" /></FormField>
      <template v-if="who !== 'nobody' || back">
        <div><p class="mb-1.5 text-sm"><span class="font-medium">Signature</span> <span class="text-quiet">Not needed. Draw with a finger or the mouse.</span></p><SignaturePad v-model="signature" /></div>
        <TextField v-model="signer" label="Signed by" autocomplete="off" :error="form.fields.value.signedBy" />
      </template>
      <p v-if="form.fields.value.signature || (form.problem.value && !Object.keys(form.fields.value).length)" role="alert" class="text-sm text-bad">{{ form.fields.value.signature ?? form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ back ? 'Take back' : who === 'nobody' ? 'Move' : 'Hand over' }}</UButton>
    </form>
  </ModalDialog>
</template>
