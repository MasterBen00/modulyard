<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

interface Values { code: string | null; pageOn: boolean; title: string; intro: string | null; remindBefore: number | ''; remindAfter: number | ''; points: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning-settings'], queryFn: () => get<{ values: Values; page: string | null }>('/api/m/learning/settings') })
const s = ref<Values>()
watch(data, (d) => { if (d) s.value = { ...d.values } }, { immediate: true })
const form = useForm()
async function save() {
  if (!(await form.submit(() => put('/api/m/learning/settings', { ...s.value, remindBefore: s.value!.remindBefore || 0, remindAfter: s.value!.remindAfter || 0 })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['learning-settings'] })
}
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.page!), 'Copied')
</script>

<template>
  <PageHeader title="Learning settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data && s" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <h2 class="font-semibold">Reminders</h2>
    <p class="text-sm text-quiet">Each is sent once by email, in the morning. It lists what is still needed.</p>
    <div class="grid gap-4 sm:grid-cols-2">
      <FormField v-slot="x" label="Days before the due date" :error="form.fields.value.remindBefore" help="0 for no reminder."><input :id="x.id" v-model.number="s.remindBefore" type="number" min="0" max="90" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Days after it" :error="form.fields.value.remindAfter" help="0 for no reminder."><input :id="x.id" v-model.number="s.remindAfter" type="number" min="0" max="90" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <label class="flex cursor-pointer items-start gap-2.5"><input v-model="s.points" type="checkbox" class="mt-1" /><span>Learners collect points and badges<span class="block text-sm text-quiet">100 points for each finished course, and the best score in percent on top. Everybody sees only their own. <RouterLink class="link" to="/r/learning.badge">Badges</RouterLink></span></span></label>
    </div>
    <h2 class="border-t border-line pt-5 font-semibold">Public page</h2>
    <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="s.pageOn" type="checkbox" class="mt-0.5" /><span>Everybody with the address can register<span class="block text-quiet">It shows the courses that are open for everybody. People confirm by email before they start.</span></span></label>
    <FormField v-slot="x" label="Title" required :error="form.fields.value.title"><input :id="x.id" v-model="s.title" class="input" maxlength="200" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    <FormField v-slot="x" label="Words above the courses"><textarea :id="x.id" v-model="s.intro" class="input min-h-24" maxlength="5000" /></FormField>
    <div v-if="data.page && data.values.pageOn" class="flex gap-2"><input class="input min-w-0" readonly :value="data.page" aria-label="Address of the page" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
