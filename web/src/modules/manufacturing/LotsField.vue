<script setup lang="ts">
import { computed } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import { following, readLots } from './lots'

const props = defineProps<{ tracking: string; count: number; error?: string; help?: string; optional?: boolean }>()
const text = defineModel<string>({ required: true })
const read = computed(() => readLots(text.value))
const next = computed(() => (props.tracking === 'SERIAL' && read.value.length === 1 && props.count > 1 && props.count <= 500 ? following(read.value[0]!, props.count) : []))
</script>

<template>
  <FormField v-slot="x" :label="tracking === 'SERIAL' ? 'Serial numbers' : 'Batch number'" :error :help="help ?? (tracking === 'SERIAL' ? 'One on each line. A scanner does that by itself.' : optional ? 'Leave it empty to use the order number.' : undefined)">
    <textarea v-if="tracking === 'SERIAL'" :id="x.id" v-model="text" class="input min-h-24 font-mono" :aria-invalid="x.invalid" :aria-describedby="x.describedby" />
    <input v-else :id="x.id" v-model="text" class="input font-mono" :aria-invalid="x.invalid" :aria-describedby="x.describedby" />
    <p v-if="tracking === 'SERIAL' && count" class="mt-1.5 flex flex-wrap items-center gap-x-3 text-sm text-quiet"><span>{{ read.length }} of {{ count }}</span><button v-if="next.length" type="button" class="link" @click="text = next.join('\n')">Count on to {{ next.at(-1) }}</button></p>
  </FormField>
</template>
