<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import Dot from './Dot.vue'
import { ANSWERS, agreed, found, type Sheet } from './kit'

/** What the owner said on the phone or at the desk. */
const props = defineProps<{ check: Sheet }>()
const emit = defineEmits<{ close: []; done: [] }>()
const lines = props.check.lines.filter((l) => found(l) && l.price !== null)
const answers = ref<Record<string, string>>({})
const by = ref(props.check.contact)
const form = useForm()
const sum = computed(() => agreed(lines, answers.value))
async function save() { if (await form.submit(() => post(`/api/garage/checks/${props.check.id}/answer`, { answers: answers.value, by: by.value }))) { toast('Written down'); emit('done') } }
</script>

<template>
  <ModalDialog title="What the owner said" @close="emit('close')"><form class="space-y-4 text-sm" novalidate @submit.prevent="save">
    <p v-if="!lines.length" class="text-quiet">Nothing has a price, so there is nothing to agree to. What wears is kept for the next visit.</p>
    <ul class="divide-y divide-line"><li v-for="l in lines" :key="l.id" class="space-y-2 py-3"><p class="flex justify-between gap-3"><span class="min-w-0"><span class="font-medium">{{ l.text }}</span><Dot class="ml-2" :colour="l.colour" /></span><span class="shrink-0 tabular-nums">{{ l.price ? formatMoney(l.price) : '' }}</span></p><select v-model="answers[l.id]" class="input" :aria-label="`Answer for ${l.text}`"><option :value="undefined" disabled>Choose</option><option v-for="(t, k) in ANSWERS" :key="k" :value="k">{{ t }}</option></select></li></ul>
    <TextField v-model="by" label="Who said it" maxlength="200" />
    <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <div class="flex items-center justify-between gap-3"><p>Agreed: <b class="tabular-nums">{{ formatMoney(sum) }}</b></p><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>
