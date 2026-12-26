<script setup lang="ts">
import { nextTick, ref, useTemplateRef } from 'vue'
import { post } from '../../core/api'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import { attempt } from '../../core/ui/toast'
import { personal, type Block } from './blocks'

/** What can be changed in one block. */
const props = defineProps<{ block: Block; mail: boolean }>()
const area = useTemplateRef<HTMLTextAreaElement | HTMLInputElement>('area')
const busy = ref(false)

async function write(make: (chosen: string) => string) {
  const at = area.value!
  const from = at.selectionStart ?? 0
  const added = make(at.value.slice(from, at.selectionEnd ?? from))
  props.block.text = at.value.slice(0, from) + added + at.value.slice(at.selectionEnd ?? from)
  await nextTick()
  at.focus()
  at.setSelectionRange(from + added.length, from + added.length)
}
const fields = personal.map((p) => ({ label: p.title, onSelect: () => void write(() => p.text) }))

async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  busy.value = true
  await attempt(async () => {
    props.block.picture = (await post<{ id: string }>('/api/m/marketing/pictures', form)).id
    props.block.src = null
  })
  busy.value = false
}
</script>

<template>
  <div class="space-y-4">
    <FormField v-if="block.type === 'HEADING' || block.type === 'BUTTON'" v-slot="x" :label="block.type === 'BUTTON' ? 'Words on the button' : 'Heading'"><input :id="x.id" ref="area" v-model="block.text" class="input" maxlength="300" /></FormField>
    <FormField v-else-if="block.type === 'TEXT'" v-slot="x" label="Text"><textarea :id="x.id" ref="area" v-model="block.text" class="input min-h-32" maxlength="10000" /></FormField>
    <div v-if="block.type === 'TEXT' || (mail && ['HEADING', 'BUTTON'].includes(block.type))" class="-mt-2 flex flex-wrap gap-1.5">
      <template v-if="block.type === 'TEXT'">
        <UButton size="xs" color="neutral" variant="outline" icon="i-lucide-bold" @click="write((t) => `**${t || 'bold words'}**`)">Bold</UButton>
        <UButton size="xs" color="neutral" variant="outline" icon="i-lucide-link" @click="write((t) => `[${t || 'words to press'}](https://)`)">Link</UButton>
      </template>
      <UDropdownMenu v-if="mail" :items="fields"><UButton size="xs" color="neutral" variant="outline" icon="i-lucide-user-round" trailing-icon="i-lucide-chevron-down">Personal field</UButton></UDropdownMenu>
    </div>
    <template v-if="block.type === 'IMAGE'">
      <div class="flex flex-wrap items-center gap-3"><FileButton label="Choose a picture" accept="image/png,image/jpeg,image/gif,image/webp" :busy @change="upload" /><span v-if="block.picture" class="text-sm text-quiet">Your picture is used.</span></div>
      <FormField v-if="!block.picture" v-slot="x" label="Or the address of a picture"><input :id="x.id" v-model="block.src" type="url" class="input" maxlength="2000" placeholder="https://" /></FormField>
      <FormField v-slot="x" label="What is in the picture" help="Read out to people who cannot see it, and shown when a mail program hides pictures."><input :id="x.id" v-model="block.alt" class="input" maxlength="300" /></FormField>
    </template>
    <FormField v-if="block.type === 'BUTTON' || block.type === 'IMAGE'" v-slot="x" :label="block.type === 'BUTTON' ? 'Goes to' : 'Goes to, when somebody presses it'" help="A web address with https://, or mailto: and an email address."><input :id="x.id" v-model="block.link" class="input" maxlength="2000" placeholder="https://" autocomplete="off" /></FormField>
    <div v-if="block.type !== 'COLUMNS' && block.type !== 'DIVIDER'" class="grid gap-4 min-[420px]:grid-cols-2">
      <FormField v-if="block.type !== 'SPACE'" v-slot="x" label="Place"><select :id="x.id" v-model="block.align" class="input"><option value="LEFT">Left</option><option value="CENTER">In the middle</option></select></FormField>
      <FormField v-if="['HEADING', 'IMAGE', 'SPACE'].includes(block.type)" v-slot="x" label="Size"><select :id="x.id" v-model="block.size" class="input"><option value="SMALL">Small</option><option value="MEDIUM">Medium</option><option value="LARGE">Large</option></select></FormField>
    </div>
  </div>
</template>
