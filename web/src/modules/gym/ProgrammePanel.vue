<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Gives this programme to a member as their own plan. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const member = ref<string | null>(null)
const from = ref(today())
const form = useForm()
const give = () => form.submit(async () => { const { id } = await post<{ id: string }>(`/api/gym/programmes/${props.record.id}/give`, { member: member.value, startsOn: from.value || null }); await router.push(`/r/gym.plan/${id}`) })
</script>

<template>
  <section v-if="!record.archived && can('gym.plan.create')" class="panel p-4 text-sm" aria-label="Give it to a member"><h2 class="font-semibold">Give it to a member</h2><p class="mt-1 text-quiet">The member gets an own copy, which you can change. A plan they follow now is finished.</p>
    <form class="mt-3 space-y-3" novalidate @submit.prevent="give"><FormField v-slot="x" label="Member" :error="form.fields.value.memberId"><LinkInput :id="x.id" v-model="member" link-to="gym.member" /></FormField><TextField v-model="from" label="First day" type="date" :error="form.fields.value.startsOn" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" :disabled="!member" :loading="form.busy.value">Make the plan</UButton></form></section>
</template>
