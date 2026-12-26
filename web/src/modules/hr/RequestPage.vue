<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, watchEffect } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import RecordPage from '../../core/records/RecordPage.vue'
import { typesQuery } from '../../core/records/types'
import PageHeader from '../../core/ui/PageHeader.vue'
import InterviewPanel from './InterviewPanel.vue'
import RequestView from './RequestView.vue'

const route = useRoute()
const router = useRouter()
const { data } = useQuery(typesQuery)
const key = computed(() => route.meta.hr as string)
const type = computed(() => data.value?.find((t) => t.key === key.value))
const id = computed(() => route.params.id as string)
const titles: Record<string, string> = { 'hr.leave_request': 'Leave request', 'hr.correction': 'Attendance correction', 'hr.claim': 'Expense claim', 'hr.interview': 'Interview' }
// Steps and documents are shown to their person on My HR.
watchEffect(() => { if (data.value && !type.value && !titles[key.value]) void router.replace((route.meta.to as string | undefined) ?? '/hr/me') })
</script>

<template>
  <RecordPage v-if="type" :key="`${key} ${id}`" :type :id="id === 'new' ? null : id" />
  <template v-else-if="data && titles[key]">
    <PageHeader :title="titles[key]!" :back="{ to: '/hr/me', title: 'My HR' }" />
    <div class="max-w-2xl space-y-6"><InterviewPanel v-if="key === 'hr.interview'" :key="id" :id full /><RequestView v-else :key="id" :type="key" :id full /></div>
  </template>
  <USkeleton v-else class="h-40 rounded-xl" aria-label="Loading" />
</template>
