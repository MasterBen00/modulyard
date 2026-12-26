<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { useRefresh } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const busy = ref(false)
const may = computed(() => props.type.canEdit && can('property.lease.create') && !props.record.archived && !['WON', 'LOST'].includes(props.record.values.state as string))
async function lease() {
  busy.value = true
  await attempt(async () => {
    const { id } = await post<{ id: string }>(`/api/property/enquiries/${props.record.id}/lease`)
    await refresh()
    await router.push(`/r/property.lease/${id}`)
  })
  busy.value = false
}
</script>

<template>
  <section v-if="may" class="panel space-y-3 p-4 text-sm" aria-label="Next step"><h2 class="font-semibold">Next step</h2><p class="text-quiet">Makes a contact of this person and starts a draft lease with the usual rent of the unit.</p><UButton icon="i-lucide-file-signature" :disabled="!record.values.unitId" :loading="busy" @click="lease">Start a lease</UButton><p v-if="!record.values.unitId" class="text-quiet">Choose the unit first.</p></section>
</template>
