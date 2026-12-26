<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import LinkInput from '../../core/records/LinkInput.vue'
import { typesQuery } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import type { Chosen } from './chat'

/** Chooses one record of any kind that the person may see. */
const model = defineModel<Chosen | null>({ required: true })
const types = useQuery(typesQuery)
const sorted = computed(() => [...(types.data.value ?? [])].sort((a, b) => a.title.localeCompare(b.title)))
const type = ref(model.value?.type ?? '')
watch(type, () => (model.value = null))
</script>

<template>
  <FormField v-slot="x" label="Kind of record"><select :id="x.id" v-model="type" class="input"><option value="" disabled>Choose</option><option v-for="t in sorted" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
  <FormField v-if="type" v-slot="x" label="Record"><LinkInput :id="x.id" :key="type" :model-value="model?.id ?? null" :link-to="type" :label="model?.name" @picked="model = $event && { type, id: $event.id, name: $event.label }" /></FormField>
</template>
