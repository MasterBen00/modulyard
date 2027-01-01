<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import NotFound from '../NotFound.vue'
import ImportPage from './ImportPage.vue'
import ListPage from './ListPage.vue'
import RecordPage from './RecordPage.vue'
import { typesQuery } from './types'
import PageProblem from '../ui/PageProblem.vue'

const route = useRoute()
const { data, error } = useQuery(typesQuery)
const type = computed(() => data.value?.find((t) => t.key === route.params.type))
const id = computed(() => (route.params.id === 'new' ? null : (route.params.id as string)))
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <p v-else-if="!data" class="text-quiet">Loading…</p>
  <NotFound v-else-if="!type" />
  <ImportPage v-else-if="route.name === 'import'" :key="type.key" :type />
  <ListPage v-else-if="!route.params.id" :key="type.key" :type />
  <RecordPage v-else :key="`${type.key} ${id}`" :type :id />
</template>
