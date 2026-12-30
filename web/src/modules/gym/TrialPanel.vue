<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const join = () => attempt(async () => { const { id } = await post<{ id: string }>(`/api/gym/trials/${props.record.id}/join`); await Promise.all(['record', 'list', 'gym'].map((k) => client.invalidateQueries({ queryKey: [k] }))); await router.push(`/r/gym.member/${id}`) }, 'Welcome to the gym')
</script>

<template>
  <section v-if="!record.archived && !['JOINED', 'LOST'].includes(String(record.values.state)) && can('gym.member.create') && can('gym.trial.edit')" class="panel p-4 text-sm" aria-label="Becomes a member"><h2 class="font-semibold">Becomes a member</h2><p class="mt-1 text-quiet">Makes a contact and a member with what is written here. After that you sell the membership.</p><UButton class="mt-3" @click="join">Make a member</UButton></section>
</template>
