<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { CLEAN, type Room } from './kit'

/** Checks guests in, or moves them to another room. */
const props = defineProps<{ id: string; guest: string; room: string | null; departure: string; move?: boolean }>()
const emit = defineEmits<{ close: []; done: [] }>()
interface About { free: Room[]; cards: { id: string; name: string; checked: boolean; complete: boolean }[]; owes: string; canOverride: boolean }
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'stay', props.id]), queryFn: () => get<About>(`/api/hotel/stays/${props.id}`) })
const chosen = ref(props.room ?? '')
watch(data, (d) => { if (d && !chosen.value && !props.move) chosen.value = (d.free.find((r) => r.clean !== 'DIRTY') ?? d.free[0])?.id ?? '' }, { immediate: true })
const types = computed(() => [...new Set(data.value?.free.map((r) => r.typeName) ?? [])])
const which = computed(() => data.value?.free.find((r) => r.id === chosen.value))
const anyway = ref(false)
const form = useForm()
async function save() {
  if (await form.submit(() => props.move ? post(`/api/hotel/stays/${props.id}/move`, { room: chosen.value || null }) : post(`/api/hotel/stays/${props.id}/arrive`, { room: chosen.value || null, anyway: anyway.value }))) emit('done')
}
</script>

<template>
  <ModalDialog :title="move ? `Another room for ${guest}` : `Check in ${guest}`" @close="emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-40 w-full" aria-label="Loading" />
    <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Room" :help="`Free until ${formatDate(departure)}`" :error="form.fields.value.room">
        <select :id="x.id" v-model="chosen" class="input"><option value="">{{ move ? 'No room yet' : 'Choose a room' }}</option><optgroup v-for="t in types" :key="t" :label="t"><option v-for="r in data.free.filter((r) => r.typeName === t)" :key="r.id" :value="r.id">{{ r.name }}{{ r.floor ? `, ${r.floor}` : '' }}, {{ CLEAN[r.clean]?.toLowerCase() }}{{ r.stepFree ? ', without steps' : '' }}</option></optgroup></select>
      </FormField>
      <p v-if="which?.note" class="text-quiet">{{ which.note }}</p>
      <template v-if="!move">
        <p v-if="Number(data.owes) > 0">Still to pay: <span class="font-medium">{{ formatMoney(data.owes) }}</span></p>
        <div>
          <p class="font-medium">Registration cards</p>
          <ul v-if="data.cards.length" class="mt-1 space-y-1"><li v-for="c in data.cards" :key="c.id" class="flex items-center gap-1.5"><UIcon :name="c.complete ? 'i-lucide-check' : 'i-lucide-circle-dashed'" class="size-4 shrink-0" :class="c.complete ? 'text-success' : 'text-warning'" /><RouterLink :to="`/r/hotel.guest_card/${c.id}`" class="link">{{ c.name }}</RouterLink><span class="text-xs text-quiet">{{ c.checked ? 'document seen' : c.complete ? 'look at the document' : 'not complete' }}</span></li></ul>
          <p v-else class="mt-1 text-quiet">Nobody filled one in yet. You can add them on the reservation.</p>
        </div>
        <label v-if="which?.clean === 'DIRTY' && can('hotel.desk.override')" class="flex items-start gap-2"><input v-model="anyway" type="checkbox" class="mt-0.5"><span>Check in although the room is not ready</span></label>
      </template>
      <p v-if="form.problem.value && !form.fields.value.room" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="emit('close')">Cancel</UButton><UButton type="submit" :loading="form.busy.value">{{ move ? 'Move' : 'Check in' }}</UButton></div>
    </form>
  </ModalDialog>
</template>
