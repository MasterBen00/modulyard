<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { useRefresh } from './times'

const props = defineProps<{ type: 'booking' | 'session'; id: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const every = ref('1')
const step = ref('WEEK')
const times = ref('4')
const skip = ref(false)
const made = ref<{ made: number; skipped: string[] } | null>(null)
async function save() {
  await form.submit(async () => { made.value = await post(`/api/bookings/${props.type}/${props.id}/repeat`, { step: step.value, every: Number(every.value) || 0, times: Number(times.value) || 0, skip: skip.value }) })
  if (made.value) await refresh()
}
</script>

<template>
  <ModalDialog title="Repeat" @close="emit('close')">
    <div v-if="made" role="status" class="space-y-3 text-sm">
      <p>{{ made.made }} more {{ made.made === 1 ? 'is' : 'are' }} planned.</p>
      <template v-if="made.skipped.length"><p class="font-medium">Left out:</p><ul class="space-y-1"><li v-for="s in made.skipped" :key="s" class="break-words">{{ s }}</li></ul></template>
      <UButton @click="emit('close')">Done</UButton>
    </div>
    <form v-else class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-4"><TextField v-model="every" label="Every" inputmode="numeric" :error="form.fields.value.every" /><FormField v-slot="x" label="Step" :error="form.fields.value.step"><select :id="x.id" v-model="step" class="input"><option value="DAY">Days</option><option value="WEEK">Weeks</option><option value="MONTH">Months</option></select></FormField></div>
      <TextField v-model="times" label="How many more times?" inputmode="numeric" help="Every one starts at the same clock time, also when the clocks change." :error="form.fields.value.times" />
      <label class="flex items-start gap-2.5 text-sm"><input v-model="skip" type="checkbox" class="mt-0.5" /><span>Leave out days that are not free<span class="block text-quiet">Otherwise nothing is planned when one day is taken.</span></span></label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm whitespace-pre-wrap text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Repeat</UButton>
    </form>
  </ModalDialog>
</template>
