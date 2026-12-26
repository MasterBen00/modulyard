<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: ['marketing-entry', props.record.id], queryFn: () => get<{ lead: string | null; link: string | null; linkName: string | null }>(`/api/m/marketing/entries/${props.record.id}`) })
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Answer them">
    <h2 class="font-semibold">Answer them</h2>
    <UButton external :to="`mailto:${encodeURIComponent(String(record.values.email))}`" color="neutral" variant="outline" icon="i-lucide-mail">Write an email</UButton>
    <RouterLink v-if="data?.lead" :to="`/r/crm.lead/${data.lead}`" class="link block">See the lead</RouterLink>
    <RouterLink v-if="data?.link" :to="`/r/marketing.tracked_link/${data.link}`" class="link block">Came through: {{ data.linkName }}</RouterLink>
    <p class="text-quiet">Anybody can fill in a form, so check who it is before you share something private. What they typed did not change the contact.</p>
  </section>
</template>
