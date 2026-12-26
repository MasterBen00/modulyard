<script lang="ts">
export interface Person { id: string; name: string; position: string | null; department: string | null; managerId: string | null; email: string | null; phone: string | null }
</script>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { can } from '../../core/session'

const props = defineProps<{ person: Person; people: Person[] }>()
const open = ref(true)
const under = computed(() => props.people.filter((p) => p.managerId === props.person.id))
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
      <UButton v-if="under.length" size="sm" color="neutral" variant="outline" :trailing-icon="open ? 'i-lucide-chevron-up' : 'i-lucide-chevron-down'" :aria-expanded="open" :aria-label="`People under ${person.name}: ${under.length}`" @click="open = !open">{{ under.length }}</UButton>
    </div>
    <ul v-if="open && under.length" class="mt-2 ml-4 space-y-2 border-l border-line pl-3 sm:ml-6 sm:pl-6"><ChartNode v-for="p in under" :key="p.id" :person="p" :people /></ul>
  </li>
</template>
