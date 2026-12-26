<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import TimeTable from './TimeTable.vue'

const route = useRoute()
const id = computed(() => route.params.id as string)
const { data } = useQuery({ queryKey: ['hr', 'chart'], queryFn: () => get<{ id: string; name: string }[]>('/api/hr/chart') })
</script>

<template>
  <PageHeader :title="data?.find((p) => p.id === id)?.name ?? 'Working time'" :back="{ to: '/hr/team', title: 'My team' }" />
  <div class="max-w-3xl"><TimeTable :key="id" :employee="id" /></div>
</template>
