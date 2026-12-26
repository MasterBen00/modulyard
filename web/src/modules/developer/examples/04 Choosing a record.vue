<!-- Finds records of any type while somebody types. It holds the id. -->
<script setup lang="ts">
import { ref } from 'vue'
import LinkInput from '../../../core/records/LinkInput.vue'
import FormField from '../../../core/ui/FormField.vue'

const member = ref<string | null>(null)
</script>

<template>
  <div class="max-w-sm">
    <FormField v-slot="f" label="Who does it"><LinkInput :id="f.id" v-model="member" link-to="platform.member" /></FormField>
  </div>
</template>
