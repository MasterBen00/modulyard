<script setup lang="ts">
import TextField from '../../core/ui/TextField.vue'

/** Who a customer is, with a trap for programs that fill in everything. People neither see it nor reach it. */
export interface Person { name: string; email: string; phone: string; website: string }
defineProps<{ fields: Record<string, string> }>()
const person = defineModel<Person>({ required: true })
</script>

<template>
  <TextField v-model="person.name" label="Your name" required autocomplete="name" maxlength="200" :error="fields.name" />
  <TextField v-model="person.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="fields.email" />
  <TextField v-model="person.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="fields.phone" />
  <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="person.website" name="website" tabindex="-1" autocomplete="off" /></div>
</template>
