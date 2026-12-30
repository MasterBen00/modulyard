<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { many } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Reply { student: string; name: string; klass: string; yes: boolean | null; text: string | null; person: string | null; at: string | null; reached: boolean }
const client = useQueryClient()
const { data: all } = useQuery({ queryKey: computed(() => ['side', 'notice', props.record.id, props.record.version]), queryFn: () => get<Reply[]>(`/api/school/notices/${props.record.id}`) })
const asks = computed(() => !!props.record.values.question)
const sent = computed(() => props.record.values.state === 'SENT')
const count = (yes: boolean | null) => all.value?.filter((r) => r.yes === yes).length ?? 0
const deaf = computed(() => all.value?.filter((r) => !r.reached) ?? [])
const sorted = computed(() => [...(all.value ?? [])].sort((a, b) => Number(a.yes !== null) - Number(b.yes !== null)))
async function answer(r: Reply, yes: boolean) { if (await attempt(() => post(`/api/school/notices/${props.record.id}`, { student: r.student, yes }))) await client.invalidateQueries({ queryKey: ['side', 'notice'] }) }
</script>

<template>
  <section v-if="all" class="panel p-4 text-sm" aria-label="Families">
    <h2 class="font-semibold">{{ sent && asks ? 'Answers' : 'Who gets it' }}</h2>
    <p v-if="sent && asks" class="mt-1">{{ count(true) }} yes, {{ count(false) }} no, <span :class="count(null) > 0 && 'text-warning'">{{ count(null) }} silent</span></p><p v-else class="mt-1 text-quiet">The families of {{ many(all.length, 'student') }}.</p>
    <p v-if="deaf.length" class="mt-2 text-warning">No email address: {{ deaf.map((r) => r.name).join(', ') }}. Call them, or give them the page on paper.</p>
    <ul v-if="sent && asks" class="mt-3 max-h-96 divide-y divide-line overflow-y-auto"><li v-for="r in sorted" :key="r.student" class="flex items-start justify-between gap-2 py-2"><span class="min-w-0"><RouterLink :to="`/r/school.student/${r.student}`" class="hover:underline">{{ r.name }}</RouterLink><span class="text-quiet">, {{ r.klass }}</span><span v-if="r.text" class="block text-xs break-words">{{ r.text }}</span></span>
      <span v-if="r.yes !== null" class="shrink-0 font-medium" :class="r.yes ? 'text-success' : 'text-bad'">{{ r.yes ? 'Yes' : 'No' }}</span><span v-else-if="can('school.notice.edit')" class="flex shrink-0 gap-1"><UButton size="xs" color="neutral" variant="outline" :aria-label="`${r.name}: yes`" @click="answer(r, true)">Yes</UButton><UButton size="xs" color="neutral" variant="outline" :aria-label="`${r.name}: no`" @click="answer(r, false)">No</UButton></span></li></ul>
  </section>
</template>
