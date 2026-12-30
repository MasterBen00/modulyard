<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { post } from '../../core/api'

/** The QR picture on a label leads here, and from here to the repair. */
const route = useRoute()
const router = useRouter()
const problem = ref('')
onMounted(async () => {
  try {
    const found = await post<{ rows: { id: string }[] }>('/api/records/repairs.job/find', { filters: [{ field: 'number', operator: 'is', value: route.params.number }], size: 1 })
    if (found.rows[0]) await router.replace(`/r/repairs.job/${found.rows[0].id}`)
    else problem.value = `There is no repair with the number ${route.params.number as string}.`
  } catch (e) { problem.value = e instanceof Error ? e.message : 'Something went wrong.' }
})
</script>

<template>
  <div v-if="problem" role="alert" class="panel max-w-lg p-5 text-sm"><p>{{ problem }}</p><RouterLink to="/repairs/board" class="link mt-3 inline-block">Open the board</RouterLink></div>
  <USkeleton v-else class="h-40 max-w-lg rounded-xl" aria-label="Loading" />
</template>
