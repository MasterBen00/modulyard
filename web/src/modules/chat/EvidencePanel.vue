<script setup lang="ts">
import { computed } from 'vue'
import { me } from '../../core/session'
import { formatDate, today } from '../../core/format'
import type { Rec } from '../../core/records/types'

/** The chats of somebody, once a second person agreed. Every download is written in the history. */
const props = defineProps<{ record: Rec }>()
const v = computed(() => props.record.values)
const open = computed(() => v.value.state === 'AGREED' && v.value.askedBy === me.value?.userId && String(v.value.openUntil) >= today())
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Chats">
    <h2 class="font-semibold">Chats</h2>
    <p v-if="v.state === 'ASKED'" class="mt-1 text-quiet">A second person has to agree. That cannot be the person who asked, or the one whose chats these are.</p>
    <p v-else-if="v.state === 'REFUSED'" class="mt-1 text-quiet">This was refused.</p>
    <template v-else>
      <p class="mt-1 text-quiet">The person who asked can download them until {{ formatDate(String(v.openUntil)) }}. Every download is kept in the history.</p>
      <UButton v-if="open" class="mt-3" icon="i-lucide-download" color="neutral" variant="outline" :href="`/api/chat/evidence/${record.id}`" external download>Download the chats</UButton>
    </template>
  </section>
</template>
