<script setup lang="ts">
import { computed, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { start } from './till'

/** Asks who somebody is. The PIN goes to the server and is never kept. */
const props = defineProps<{ managers?: boolean; first?: string; button: string; work: (who: string, pin: string) => Promise<unknown>; disabled?: boolean }>()
const emit = defineEmits<{ done: [] }>()
const people = computed(() => start.value!.cashiers.filter((c) => c.ready && (!props.managers || c.manager)))
const who = ref(people.value.some((c) => c.id === props.first) ? props.first! : (people.value[0]?.id ?? ''))
const pin = ref('')
const form = useForm()
async function send() {
  const typed = pin.value
  const ok = await form.submit(() => props.work(who.value, typed))
  pin.value = ''
  if (ok) emit('done')
}
const press = (key: string) => (pin.value = key === '⌫' ? pin.value.slice(0, -1) : (pin.value + key).slice(0, 8))
</script>

<template>
  <p v-if="!people.length" class="text-sm text-quiet">{{ managers ? 'No manager has a PIN yet.' : 'Nobody has a PIN yet.' }} Set one under Till settings.</p>
  <form v-else class="space-y-4" novalidate @submit.prevent="send">
    <slot :fields="form.fields.value" />
    <FormField v-slot="f" :label="managers ? 'Manager' : 'Cashier'" :error="form.fields.value.cashierId"><select :id="f.id" v-model="who" class="input min-h-11"><option v-for="c in people" :key="c.id" :value="c.id">{{ c.name }}</option></select></FormField>
    <FormField v-slot="f" label="PIN" :error="form.fields.value.pin"><input :id="f.id" v-model="pin" type="password" inputmode="numeric" autocomplete="off" maxlength="8" class="input min-h-11 text-center text-xl tracking-[0.5em]" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
    <div class="grid grid-cols-3 gap-2" aria-hidden="true">
      <template v-for="k in ['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', '⌫']" :key="k"><span v-if="!k" /><button v-else type="button" tabindex="-1" class="quiet-button min-h-12 rounded-lg text-lg" @click="press(k)">{{ k }}</button></template>
    </div>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" size="xl" block :loading="form.busy.value" :disabled="disabled || pin.length < 4">{{ button }}</UButton>
  </form>
</template>
