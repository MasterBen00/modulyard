<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { listWith } from '../../core/records/address'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const until = ref(today())
const form = useForm()
const collect = () => form.submit(async () => { const { id } = await post<{ id: string }>('/api/pharmacy/claims', { planId: props.record.id, until: until.value }); await client.invalidateQueries({ queryKey: ['list'] }); await router.push(`/r/pharmacy.claim/${id}`) })
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Claims"><h2 class="font-semibold">Claims</h2>
    <form v-if="can('pharmacy.claim.edit') && !record.archived" class="space-y-3" novalidate @submit.prevent="collect"><TextField v-model="until" type="date" label="Everything handed out until" :max="today()" :error="form.fields.value.until" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="sm" icon="i-lucide-file-stack" :loading="form.busy.value">Make a claim</UButton></form>
    <p v-if="can('pharmacy.claim.view')"><RouterLink :to="listWith('pharmacy.claim', [{ field: 'planId', operator: 'is', value: record.id }])" class="link">All claims to this insurer</RouterLink></p></section>
</template>
