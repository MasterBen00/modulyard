<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { get } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One } from '../../core/records/types'

/** A link field that finds the name of what is chosen already by itself. */
const props = defineProps<{ id?: string; linkTo: string; where?: string; invalid?: boolean; describedby?: string }>()
const model = defineModel<string | null>({ required: true })
const label = ref<string>()
onMounted(async () => {
  if (model.value) label.value = await get<One>(`/api/records/${props.linkTo}/${model.value}`).then((o) => String(o.record.values.name ?? ''), () => 'Chosen already')
})
</script>

<template>
  <LinkInput :id v-model="model" :link-to :where :label :invalid :describedby />
</template>
