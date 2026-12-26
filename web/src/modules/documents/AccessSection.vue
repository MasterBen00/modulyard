<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { can } from '../../core/session'
import AccessDialog from './AccessDialog.vue'
import { api, levelTitle, type AccessView } from './documents'

/** Who can open this, and which rule gave them access. */
const props = defineProps<{ id: string; folder?: boolean; name: string; archived?: boolean }>()
const path = computed(() => `${api}/${props.folder ? 'folders/' : ''}${props.id}/access`)
const { data, error } = useQuery({ queryKey: computed(() => ['documents', 'access', props.id]), queryFn: () => get<AccessView>(path.value), retry: false })
const editing = ref(false)
const all = ref(false)
const people = computed(() => (all.value ? data.value?.people : data.value?.people.slice(0, 5)) ?? [])
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Access">
    <div class="mb-2 flex items-center justify-between gap-2">
      <h2 class="font-semibold">Who can open this</h2>
      <UButton v-if="data?.level === 3 && !archived && can(folder ? 'documents.folder.edit' : 'documents.document.edit')" size="sm" color="neutral" variant="outline" @click="editing = true">Change access</UButton>
    </div>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-20" aria-label="Loading" />
    <template v-else>
      <ul class="divide-y divide-line">
        <li v-for="p in people" :key="p.id" class="py-2">
          <p class="flex justify-between gap-2"><span class="min-w-0 truncate font-medium">{{ p.name }}</span><span class="shrink-0 text-quiet">{{ levelTitle(p.level) }}</span></p>
          <p v-for="w in p.why" :key="w" class="break-words text-quiet">{{ w }}</p>
        </li>
      </ul>
      <button v-if="data.people.length > 5" type="button" class="link mt-2" @click="all = !all">{{ all ? 'Show fewer' : `Show all ${data.people.length} people` }}</button>
      <p v-if="data.ownRulesOnly" class="mt-2 text-quiet">Only the rules of this folder count, not those above it.</p>
    </template>
    <AccessDialog v-if="editing && data" :path :folder="!!folder" :name :view="data" @close="editing = false" />
  </section>
</template>
