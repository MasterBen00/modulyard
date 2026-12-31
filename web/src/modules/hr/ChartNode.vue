<script lang="ts">
export interface Person { id: string; name: string; position: string | null; department: string | null; managerId: string | null; email: string | null; phone: string | null }
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { can } from '../../core/session'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'

/** all: everything is open. In a big company only the top is, until somebody opens more. */
const props = defineProps<{ person: Person; under: Map<string, Person[]>; all: boolean; depth: number }>()
const wanted = ref<boolean | null>(null)
const open = computed(() => wanted.value ?? (props.all || props.depth < 1))
const team = computed(() => props.under.get(props.person.id) ?? [])
const { shown, left, more } = useFirst(team, 50)
</script>

<template>
  <li>
    <div class="panel flex max-w-xl items-center gap-3 px-4 py-3 text-sm">
      <UAvatar :alt="person.name" size="md" />
      <div class="min-w-0 flex-1">
        <RouterLink v-if="can('hr.employee.view')" :to="`/r/hr.employee/${person.id}`" class="block font-medium break-words hover:underline">{{ person.name }}</RouterLink>
        <span v-else class="block font-medium break-words">{{ person.name }}</span>
        <span class="block break-words text-quiet">{{ [person.position, person.department].filter(Boolean).join(', ') || 'No position yet' }}</span>
      </div>
      <UButton v-if="person.phone" color="neutral" variant="ghost" icon="i-lucide-phone" :to="`tel:${person.phone}`" :aria-label="`Call ${person.name}`" />
      <UButton v-if="person.email" color="neutral" variant="ghost" icon="i-lucide-mail" :to="`mailto:${person.email}`" :aria-label="`Email ${person.name}`" />
      <UButton v-if="team.length" size="sm" color="neutral" variant="outline" :trailing-icon="open ? 'i-lucide-chevron-up' : 'i-lucide-chevron-down'" :aria-expanded="open" :aria-label="`People under ${person.name}: ${team.length}`" @click="wanted = !open">{{ team.length }}</UButton>
    </div>
    <template v-if="open && team.length"><ul class="mt-2 ml-4 space-y-2 border-l border-line pl-3 sm:ml-6 sm:pl-6"><ChartNode v-for="p in shown" :key="p.id" :person="p" :under :all :depth="depth + 1" /></ul><ShowMore :left @more="more" /></template>
  </li>
</template>
