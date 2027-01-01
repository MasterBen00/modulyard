<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import NotFound from '../../core/NotFound.vue'
import RecordPage from '../../core/records/RecordPage.vue'
import { typesQuery } from '../../core/records/types'
import TicketPage from './TicketPage.vue'
import PageProblem from '../../core/ui/PageProblem.vue'

const route = useRoute()
const { data, error } = useQuery(typesQuery)
const type = computed(() => data.value?.find((t) => t.key === 'helpdesk.ticket'))
// A new ticket starts as new, and its owner is always the person it is assigned to.
const short = computed(() => type.value && { ...type.value, fields: type.value.fields.filter((f) => !['ownerId', 'state'].includes(f.name)) })
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <p v-else-if="!data" class="text-quiet">Loading…</p>
  <NotFound v-else-if="!type || !short" />
  <RecordPage v-else-if="route.params.id === 'new'" :id="null" :type="short" />
  <TicketPage v-else :id="(route.params.id as string)" :key="(route.params.id as string)" :type />
</template>
