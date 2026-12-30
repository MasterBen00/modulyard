<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { colour, many, plus, type TodayLesson } from './kit'

/** Lessons of teachers who are away, and who can give them. */
interface Day { date: string; closed: string | null; lessons: TodayLesson[]; canEdit: boolean }
interface Free { id: string; name: string; sameSubject: boolean; covers: number }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const { data: d, error } = useQuery({ queryKey: computed(() => ['school', 'cover', date.value]), queryFn: () => get<Day>(`/api/school/cover?date=${date.value}`), placeholderData: (x) => x })
function go(day: string) { void router.replace({ query: { date: day === today() ? undefined : day } }) }
const editing = ref<TodayLesson | null>(null)
const { data: free } = useQuery({ queryKey: computed(() => ['school', 'free', editing.value?.lesson.slot, date.value]), queryFn: () => get<Free[]>(`/api/school/cover/free?slot=${editing.value!.lesson.slot}&date=${date.value}`), enabled: computed(() => !!editing.value) })
const who = ref('')
const room = ref('')
const note = ref('')
const form = useForm()
function open(l: TodayLesson) { editing.value = l; who.value = l.cancelled ? 'none' : (l.cover ?? ''); room.value = ''; note.value = l.note ?? ''; form.problem.value = '' }
async function save() {
  const ok = await form.submit(() => put('/api/school/cover', { slot: editing.value!.lesson.slot, date: date.value, teacher: who.value && who.value !== 'none' ? who.value : null, cancelled: who.value === 'none', room: room.value.trim() || null, note: note.value.trim() || null }))
  if (ok) { editing.value = null; await client.invalidateQueries({ queryKey: ['school'] }) }
}
</script>

<template>
  <PageHeader title="Cover for teachers" :note="formatDate(date)">
    <div class="flex items-center gap-1" role="group" aria-label="Day"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="go(plus(date, -1))" /><input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" @click="go(plus(date, 1))" /></div>
    <UButton icon="i-lucide-user-x" to="/r/school.away/new">Somebody is away</UButton>
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="d.closed" class="panel p-6 text-sm">No school on this day: {{ d.closed }}.</p>
  <p v-else-if="!d.lessons.length" class="panel p-6 text-sm">Every lesson has its own teacher on this day.</p>
  <ul v-else class="grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-3" aria-label="Lessons to cover">
    <li v-for="l in d.lessons" :key="l.lesson.slot" class="panel flex flex-col gap-2 border-l-4 p-4 text-sm" :class="colour(l.lesson.colour)">
      <div class="flex justify-between gap-2"><p class="font-semibold">{{ l.lesson.subject }}, {{ l.lesson.className }}</p><p class="text-quiet tabular-nums">{{ l.starts }}</p></div>
      <p><span :class="l.away && 'line-through'">{{ l.lesson.teacherName ?? 'Nobody' }}</span><span v-if="l.cancelled" class="block text-warning">Does not happen</span><span v-else-if="l.cover" class="block font-medium text-success">{{ l.coverName }}</span><span v-else-if="l.away" class="block text-bad">Nobody yet</span><span v-if="l.note" class="block">{{ l.note }}</span></p>
      <UButton v-if="d.canEdit" class="mt-auto self-start" size="sm" :color="l.away && !l.cover && !l.cancelled ? 'primary' : 'neutral'" :variant="l.away && !l.cover && !l.cancelled ? 'solid' : 'outline'" :aria-label="`Who gives ${l.lesson.subject} in ${l.lesson.className} at ${l.starts}?`" @click="open(l)">{{ l.cover || l.cancelled ? 'Change' : 'Find somebody' }}</UButton>
    </li>
  </ul>
  <ModalDialog v-if="editing" :title="`${editing.lesson.subject}, ${editing.lesson.className}, ${editing.starts}`" @close="editing = null">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <fieldset class="space-y-1"><legend class="mb-1.5 font-medium">Who gives this lesson?</legend>
        <USkeleton v-if="!free" class="h-24" aria-label="Loading" /><template v-else>
          <label v-for="f in free" :key="f.id" class="flex items-start gap-2 rounded-md border border-line p-2.5 has-checked:border-brand has-checked:bg-brand/10"><input v-model="who" type="radio" :value="f.id" class="mt-0.5"><span>{{ f.name }}<span class="block text-xs text-quiet">{{ f.sameSubject ? 'Teaches this subject, ' : '' }}{{ f.covers ? `helped ${many(f.covers, 'time')} this year` : 'did not help yet this year' }}</span></span></label>
          <p v-if="!free.length" class="text-quiet">No other teacher is free at this time.</p>
          <label class="flex items-center gap-2 rounded-md border border-line p-2.5 has-checked:border-brand has-checked:bg-brand/10"><input v-model="who" type="radio" value="none">The lesson does not happen</label><label class="flex items-center gap-2 p-2.5"><input v-model="who" type="radio" value="">Not decided yet</label>
        </template></fieldset>
      <TextField v-model="room" label="Another room" maxlength="100" /><TextField v-model="note" label="What to do" maxlength="500" placeholder="Such as: exercises on page 12" />
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="editing = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
