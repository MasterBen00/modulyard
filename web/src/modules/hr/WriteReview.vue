<script setup lang="ts">
import { ref } from 'vue'
import { post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { ratings, type Colleague, type Review } from './growth'
import { useRefresh } from './hr'

/** What the person who writes a review sees, until it is shared. */
const props = defineProps<{ review: Review; colleagues: Colleague[] }>()
const refresh = useRefresh()
const form = useForm()
const asking = useForm()
const values = ref({ text: props.review.text ?? '', rating: props.review.rating, plan: props.review.plan ?? '', planUntil: props.review.planUntil ?? '' })
const question = ref({ person: null as string | null, question: '' })
const sure = ref(false)
const save = () => put(`/api/hr/growth/reviews/${props.review.id}`, { ...values.value, planUntil: values.value.planUntil || null })
async function keep() {
  if (await form.submit(save)) { toast('Saved. Only you and HR see it.'); await refresh() }
}
async function share() {
  if (!sure.value) { sure.value = true; return }
  if (await form.submit(async () => { await save(); await post(`/api/hr/growth/reviews/${props.review.id}/share`, {}) })) { toast('Shared'); await refresh() }
  sure.value = false
}
async function ask() {
  if (!(await asking.submit(() => post(`/api/hr/growth/reviews/${props.review.id}/ask`, question.value)))) return
  toast('Asked')
  question.value = { person: null, question: question.value.question }
  await refresh()
}
</script>

<template>
  <div class="space-y-6">
    <div v-if="review.selfText" class="border-l-2 border-line pl-3"><h3 class="font-medium">{{ review.person }} says</h3><p class="mt-1 break-words whitespace-pre-line">{{ review.selfText }}</p></div>
    <p v-else class="text-quiet">{{ review.person }} has not written the own part yet.</p>
    <form class="space-y-4" novalidate @submit.prevent="keep">
      <FormField v-slot="x" label="Your review" :error="form.fields.value.text"><textarea :id="x.id" v-model="values.text" class="input min-h-32" rows="6" /></FormField>
      <FormField v-slot="x" label="Rating" :error="form.fields.value.rating"><select :id="x.id" v-model="values.rating" class="input"><option :value="null">No rating</option><option v-for="(title, n) in ratings" :key="n" :value="Number(n)">{{ title }}</option></select></FormField>
      <FormField v-slot="x" label="What should get better" help="Leave this empty when nothing has to." :error="form.fields.value.plan"><textarea :id="x.id" v-model="values.plan" class="input min-h-16" rows="3" /></FormField>
      <TextField v-if="values.plan" v-model="values.planUntil" label="By when" type="date" :error="form.fields.value.planUntil" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <p v-if="sure" role="status">{{ review.person }} will read it, and you cannot change it after that.</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value">Save</UButton><UButton type="button" :loading="form.busy.value" @click="share">{{ sure ? 'Yes, share it now' : `Share with ${review.person}` }}</UButton></div>
    </form>
    <div class="border-t border-line pt-4">
      <h3 class="font-medium">Feedback from colleagues</h3>
      <p class="text-quiet">You and HR read it. {{ review.person }} does not.</p>
      <ul v-if="review.feedback.length" class="mt-3 space-y-3"><li v-for="f in review.feedback" :key="f.person"><span class="font-medium">{{ f.person }}</span><span class="block text-quiet">{{ f.question }}</span><span class="block break-words whitespace-pre-line">{{ f.answer ?? 'Has not answered yet.' }}</span></li></ul>
      <form class="mt-4 grid grid-cols-1 items-start gap-3 sm:grid-cols-[12rem_minmax(0,1fr)_auto]" novalidate @submit.prevent="ask">
        <FormField v-slot="x" label="Ask" :error="asking.fields.value.person"><select :id="x.id" v-model="question.person" class="input"><option :value="null">Choose</option><option v-for="c in colleagues" :key="c.id" :value="c.id">{{ c.name }}</option></select></FormField>
        <TextField v-model="question.question" label="Question" :error="asking.fields.value.question" />
        <UButton type="submit" color="neutral" variant="outline" class="sm:mt-6" :loading="asking.busy.value">Send</UButton>
      </form>
    </div>
  </div>
</template>
