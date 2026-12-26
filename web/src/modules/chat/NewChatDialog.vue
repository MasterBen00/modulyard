<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { api, useRefresh, type Kind, type Person } from './chat'
import PeoplePicker from './PeoplePicker.vue'

/** @prop about the record a new channel is about */
const props = defineProps<{ kind: 'MESSAGE' | 'CHANNEL'; mayAnnounce?: boolean; about?: { type: string; id: string; name: string } }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const people = ref<Person[]>([])
const kind = ref<Kind>(props.about ? 'PRIVATE' : 'PUBLIC')
const name = ref(props.about?.name.slice(0, 80) ?? '')
const topic = ref('')
const kinds = computed(() => ([
  ['PUBLIC', 'Public', 'Everyone who may use team chat can find and read it.'],
  ['PRIVATE', 'Private', 'Only the people in it can read it or see that it exists. That goes for owners of the company too.'],
  ['ANNOUNCEMENT', 'Announcements', 'Everyone reads it. Only its managers start messages.'],
] as [Kind, string, string][]).filter(([k]) => k !== 'ANNOUNCEMENT' || props.mayAnnounce))

async function start() {
  let id = ''
  const ids = people.value.map((p) => p.id)
  const worked = await form.submit(async () => {
    id = (await (props.kind === 'MESSAGE' ? post<{ id: string }>(`${api}/direct`, { people: ids })
      : post<{ id: string }>(`${api}/channels`, { kind: kind.value, name: name.value, topic: topic.value, people: kind.value === 'ANNOUNCEMENT' ? [] : ids, recordType: props.about?.type, recordId: props.about?.id }))).id
  })
  if (!worked) return
  await refresh()
  emit('close')
  await router.push(`/chat/${id}`)
}
</script>

<template>
  <ModalDialog :title="props.kind === 'MESSAGE' ? 'New message' : about ? 'Start a chat about this' : 'New channel'" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="start">
      <template v-if="props.kind === 'CHANNEL'">
        <fieldset class="space-y-2.5 text-sm">
          <legend class="mb-1.5 font-medium">Who can read it</legend>
          <label v-for="[k, title, help] in kinds" :key="k" class="flex items-start gap-2.5"><input v-model="kind" type="radio" name="kind" :value="k" class="mt-1 accent-brand" /><span><span class="font-medium">{{ title }}</span><span class="block text-quiet">{{ help }}</span></span></label>
        </fieldset>
        <TextField v-model="name" label="Name" required maxlength="80" :error="form.fields.value.name" />
        <TextField v-model="topic" label="What it is for" maxlength="500" :error="form.fields.value.topic" />
      </template>
      <FormField v-if="props.kind === 'MESSAGE' || kind !== 'ANNOUNCEMENT'" v-slot="x" :label="props.kind === 'MESSAGE' ? 'To' : 'Add people'" :error="form.fields.value.people" :help="props.kind === 'MESSAGE' ? 'Several people make a group. Nobody makes a place for your own notes.' : undefined"><PeoplePicker :id="x.id" v-model="people" :describedby="x.describedby" :invalid="x.invalid" /></FormField>
      <p v-if="about" class="text-sm text-quiet">People in the chat see the record only when their own rights allow it.</p>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ props.kind === 'MESSAGE' ? 'Open chat' : 'Start channel' }}</UButton>
    </form>
  </ModalDialog>
</template>
