<!-- Every field has a name, and its help and its problem are read out with it. -->
<script setup lang="ts">
import { ref } from 'vue'
import FormField from '../../../core/ui/FormField.vue'
import TextField from '../../../core/ui/TextField.vue'

const name = ref('')
const size = ref('M')
const about = ref('')
const tell = ref(true)
</script>

<template>
  <div class="grid gap-4 sm:grid-cols-2">
    <TextField v-model="name" label="Name" required help="As it should be printed." />
    <TextField v-model="name" label="Name with a problem" error="Another one has this name." />
    <FormField v-slot="f" label="Size"><select :id="f.id" v-model="size" class="input"><option>S</option><option>M</option><option>L</option></select></FormField>
    <FormField v-slot="f" label="About"><textarea :id="f.id" v-model="about" class="input min-h-20" /></FormField>
    <label class="flex items-center gap-2.5 text-sm"><input v-model="tell" type="checkbox" />Tell the customer</label>
  </div>
</template>
