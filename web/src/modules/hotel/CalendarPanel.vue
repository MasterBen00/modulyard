<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', 'calendar', props.record.id]), queryFn: () => get<{ address: string }>(`/api/hotel/calendars/${props.record.id}`) })
async function copy() { if (await attempt(async () => { await navigator.clipboard.writeText(data.value!.address); return true })) toast('Copied') }
async function read() { if (await attempt(() => post(`/api/hotel/calendars/${props.record.id}/read`), 'It is read in a moment')) setTimeout(() => void client.invalidateQueries({ queryKey: ['record'] }), 4000) }
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Both ways">
    <h2 class="font-semibold">Both ways</h2>
    <p>Give this address to the other site, so it knows when the room is taken here. It says nothing about your guests.</p>
    <p class="rounded-md border border-line bg-quiet/5 p-2 text-xs break-all">{{ data.address }}</p>
    <div class="flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton><UButton v-if="record.values.address && can('hotel.calendar.edit')" size="sm" color="neutral" variant="outline" icon="i-lucide-refresh-cw" @click="read">Read theirs now</UButton></div>
    <p class="text-xs text-quiet">Calendars are read every hour, not at once. For rooms that sell fast, keep one room back for each site.</p>
  </section>
</template>
