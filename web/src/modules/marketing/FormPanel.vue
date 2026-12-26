<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import { listWith } from '../../core/records/address'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['marketing-form', props.record.id, props.record.version]), queryFn: () => get<{ address: string; open: boolean; answers: number }>(`/api/m/marketing/forms/${props.record.id}`) })
const list = listWith('marketing.entry', [{ field: 'formId', operator: 'is', value: props.record.id }])
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Page of this form">
    <h2 class="font-semibold">Page of this form</h2>
    <UButton :to="`/marketing/design/form/${record.id}`" color="neutral" variant="outline" icon="i-lucide-pencil-ruler">Text and pictures on the page</UButton>
    <template v-if="data">
      <template v-if="data.open"><p class="text-quiet">Link to it from your website, a message or a poster.</p><CopyAddress :address="data.address" label="Address of the form" /><UButton color="neutral" variant="outline" icon="i-lucide-external-link" external :to="data.address" target="_blank">Open the page</UButton></template>
      <p v-else>The page is closed. Tick "Open for answers" and save to open it.</p>
      <RouterLink :to="list" class="link block">{{ formatNumber(data.answers) }} {{ data.answers === 1 ? 'answer' : 'answers' }}</RouterLink>
    </template>
    <p v-if="!record.values.wording" class="text-quiet">Without a text for the permission, people can only ask something. They will not get campaign mail.</p>
  </section>
</template>
