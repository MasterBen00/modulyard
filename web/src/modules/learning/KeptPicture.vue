<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { picture } from './phone'

const props = defineProps<{ path: string; text: string }>()
const src = ref('')
const failed = ref(false)
onMounted(async () => { src.value = await picture(props.path).catch(() => props.path) })
onBeforeUnmount(() => { if (src.value.startsWith('blob:')) URL.revokeObjectURL(src.value) })
</script>

<template>
  <p v-if="failed" class="panel p-4 text-sm text-quiet">This picture is not on this phone yet<template v-if="text">: {{ text }}</template></p>
  <img v-else-if="src" :src :alt="text" class="h-auto max-w-full rounded-lg" @error="failed = true" />
</template>
