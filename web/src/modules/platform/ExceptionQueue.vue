<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { countOf, iconFor, type Finding, type Watched } from './watches'

const props = defineProps<{ title: string; keys: string }>()
const { data, error, isFetching, refetch } = useQuery({
  queryKey: computed(() => ['list', 'exception-queue', props.keys]),
  queryFn: () => get<Watched[]>(`/api/morning/focus?keys=${props.keys}`),
})
const form = useForm()
const selected = ref<{ key: string; id: string; text: string } | null>(null)
const assigneeId = ref<string | null>(null)
const dueOn = ref(today())

function assign(check: Watched, finding: Finding) {
  if (!finding.recordId) return
  assigneeId.value = null
  dueOn.value = today()
  form.problem.value = ''
  form.fields.value = {}
  selected.value = { key: check.key, id: finding.recordId, text: finding.text }
}

async function save() {
  const entry = selected.value
  if (!entry) return
  if (await form.submit(() => post(`/api/morning/focus/${entry.key}/${entry.id}/task`, { assigneeId: assigneeId.value, dueOn: dueOn.value || null }))) {
    selected.value = null
    await refetch()
  }
}
</script>

<template>
  <PageHeader :title>
    <UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" :loading="isFetching" @click="refetch()">Refresh</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-4 text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data && !data.length" icon="i-lucide-lock" title="No exception queues available" description="These queues use your record permissions." />
  <div v-else-if="data" class="grid items-start gap-4 lg:grid-cols-2">
    <section v-for="check in data" :key="check.key" :aria-label="check.title" class="panel min-w-0 space-y-2 p-4 text-sm">
      <div class="flex items-start gap-2">
        <UIcon :name="iconFor[check.kind]" class="mt-0.5 size-4 shrink-0 text-brand" />
        <h2 class="min-w-0 flex-1 font-semibold">{{ check.title }}</h2>
        <span v-if="!check.failed" class="shrink-0 tabular-nums text-quiet">{{ countOf(check) }}</span>
      </div>
      <p v-if="check.failed" role="status" class="text-bad">Could not check these records.</p>
      <p v-else-if="!check.findings.length" class="text-quiet">Nothing to follow up.</p>
      <template v-else>
        <p class="text-quiet">{{ check.why }}</p>
        <ul class="divide-y divide-line">
          <li v-for="finding in check.findings" :key="finding.link" class="flex flex-wrap items-center justify-between gap-2 py-2 last:pb-0">
            <div class="min-w-0">
              <RouterLink :to="finding.link" class="link break-words">{{ finding.text }}</RouterLink>
              <p v-if="finding.followUp" class="text-quiet">{{ finding.followUp.assignee }}<template v-if="finding.followUp.dueOn"> · due {{ formatDate(finding.followUp.dueOn) }}</template></p>
            </div>
            <UButton v-if="finding.recordId && !finding.followUp" size="xs" variant="outline" color="neutral" @click="assign(check, finding)">Assign</UButton>
          </li>
        </ul>
      </template>
    </section>
  </div>
  <ModalDialog v-if="selected" title="Assign follow-up" @close="selected = null">
    <form class="space-y-3" @submit.prevent="save">
      <p class="text-sm">{{ selected.text }}</p>
      <FormField v-slot="f" label="Assigned to" :error="form.fields.value.assigneeId"><LinkInput :id="f.id" v-model="assigneeId" link-to="platform.member" name="Assigned to" /></FormField>
      <FormField v-slot="f" label="Due date" :error="form.fields.value.dueOn"><input :id="f.id" v-model="dueOn" type="date" class="input" required /></FormField>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Assign follow-up</UButton>
    </form>
  </ModalDialog>
</template>
