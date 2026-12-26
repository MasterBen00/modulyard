<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

/** What people miss for their position, and the courses that teach it. */
interface Gap { user: string; person: string; position: string; skill: string; skillName: string; level: number | null; needed: number; courses: { course: string; name: string; level: number; state: string | null }[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning', 'skill-gaps'], queryFn: () => get<{ on: boolean; gaps: Gap[] }>('/api/m/learning/skill-gaps') })
const people = computed(() => {
  const all = new Map<string, { user: string; person: string; position: string; gaps: Gap[] }>()
  for (const g of data.value?.gaps ?? []) (all.get(g.user) ?? all.set(g.user, { user: g.user, person: g.person, position: g.position, gaps: [] }).get(g.user)!).gaps.push(g)
  return [...all.values()]
})
const busy = ref('')
async function add(g: Gap, course: string, name: string) {
  busy.value = g.user + course
  await attempt(() => post(`/api/m/learning/courses/${course}/enrol`, { how: 'PERSON', users: [g.user] }), `${g.person} learns ${name}`)
  busy.value = ''
  await client.invalidateQueries({ queryKey: ['learning'] })
}
</script>

<template>
  <PageHeader title="Skills to learn" note="What positions need and people do not have yet, with the courses that teach it. A finished course writes the skill into HR." />
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40" aria-label="Loading" />
  <p v-else-if="!data.on" class="panel p-5 text-sm">This needs the HR module, which keeps the skills of people and positions.</p>
  <p v-else-if="!people.length" class="panel p-5 text-sm">Nobody misses a skill. You set what a position needs on the <RouterLink class="link" to="/r/hr.position">position</RouterLink>.</p>
  <ul v-else class="max-w-3xl space-y-4">
    <li v-for="p in people" :key="p.user" class="panel p-4 text-sm">
      <h2 class="font-semibold">{{ p.person }} <span class="font-normal text-quiet">{{ p.position }}</span></h2>
      <ul class="mt-2 divide-y divide-line">
        <li v-for="g in p.gaps" :key="g.skill" class="grid gap-2 py-3 sm:grid-cols-[14rem_1fr]">
          <div><p class="font-medium">{{ g.skillName }}</p><p class="text-quiet">Needs level {{ g.needed }}, {{ g.level === null ? 'has no valid proof' : `has level ${g.level}` }}</p></div>
          <p v-if="!g.courses.length" class="text-quiet">No open course teaches this yet.</p>
          <ul v-else class="space-y-2"><li v-for="c in g.courses" :key="c.course" class="flex items-center justify-between gap-3">
            <span class="min-w-0"><RouterLink class="link break-words" :to="`/r/learning.course/${c.course}`">{{ c.name }}</RouterLink> <span class="text-quiet">to level {{ c.level }}</span></span>
            <span v-if="c.state" class="shrink-0 text-quiet">Learning now</span><UButton v-else size="sm" color="neutral" variant="outline" :loading="busy === g.user + c.course" :aria-label="`Add ${g.person} to ${c.name}`" @click="add(g, c.course, c.name)">Add to course</UButton></li></ul>
        </li>
      </ul>
    </li>
  </ul>
</template>
