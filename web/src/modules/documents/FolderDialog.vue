<script setup lang="ts">
import { ref } from 'vue'
import { post, put } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { api, useRefresh, type Folder } from './documents'

const props = defineProps<{ parent: Folder | null }>()
const emit = defineEmits<{ close: []; made: [id: string] }>()
const refresh = useRefresh()
const form = useForm()
const name = ref('')
const everyone = ref(0)
async function save() {
  const worked = await form.submit(async () => {
    const { id } = await post<{ id: string }>('/api/records/documents.folder', { name: name.value, parentId: props.parent?.id ?? null })
    if (everyone.value) await put(`${api}/folders/${id}/access`, { ownRulesOnly: false, rules: [{ everyone: true, level: everyone.value }] })
    await refresh()
    emit('made', id)
  })
  if (worked) emit('close')
}
</script>

<template>
  <ModalDialog :title="parent ? `New folder in ${parent.name}` : 'New folder'" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <TextField v-model="name" label="Name" required maxlength="200" :error="form.fields.value.name" />
      <FormField v-if="!parent" v-slot="x" label="Who else can use it?" help="You can give access to single people and roles later.">
        <select :id="x.id" v-model.number="everyone" class="input" :aria-describedby="x.describedby"><option :value="0">Only me and the owners of the company</option><option :value="1">Everyone can open it</option><option :value="2">Everyone can open and add to it</option></select>
      </FormField>
      <p v-else class="text-sm text-quiet">Whoever can use {{ parent.name }} can use this folder too.</p>
      <p v-if="form.problem.value && !form.fields.value.name" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Make folder</UButton>
    </form>
  </ModalDialog>
</template>
