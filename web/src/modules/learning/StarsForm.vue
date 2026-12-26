<script setup lang="ts">
import { ref, watch } from 'vue'
import { put } from '../../core/api'
import { toast } from '../../core/ui/toast'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'

/** Stars and a few words, which can be changed later. */
const props = defineProps<{ title: string; ask: string; path: string; name: string; given: { stars: number | null; text: string | null } | null }>()
const emit = defineEmits<{ saved: [] }>()
const stars = ref(0)
const said = ref('')
const form = useForm()
watch(() => props.given, (g) => { stars.value = g?.stars ?? 0; said.value = g?.text ?? '' }, { immediate: true })
async function tell() {
  if (!(await form.submit(() => put(props.path, { stars: stars.value || null, text: said.value })))) return
  toast('Thank you')
  emit('saved')
}
</script>

<template>
  <form class="panel space-y-4 p-5" novalidate @submit.prevent="tell">
    <h2 class="font-semibold">{{ title }}</h2>
    <fieldset><legend class="mb-1.5 text-sm font-medium">Stars</legend>
      <div class="flex gap-1"><label v-for="n in 5" :key="n" class="cursor-pointer rounded-md p-1 has-focus-visible:outline-2 has-focus-visible:outline-brand"><input v-model="stars" type="radio" :name="name" :value="n" class="sr-only" /><span class="sr-only">{{ n }} of 5</span><UIcon name="i-lucide-star" class="block size-6" :class="n <= stars ? 'text-brand' : 'text-quiet opacity-50'" /></label></div>
      <p v-if="form.fields.value.stars" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.stars }}</p>
    </fieldset>
    <FormField v-slot="x" :label="ask"><textarea :id="x.id" v-model="said" class="input min-h-20" maxlength="5000" /></FormField>
    <UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value">{{ given?.stars ? 'Change' : 'Send' }}</UButton>
  </form>
</template>
