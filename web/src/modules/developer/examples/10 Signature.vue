<!-- Works with a finger, a pen or a mouse. It holds a picture, or null while it is empty. -->
<script setup lang="ts">
import { ref } from 'vue'
import SignaturePad from '../../../core/ui/SignaturePad.vue'

const signature = ref<string | null>(null)
</script>

<template>
  <div class="max-w-md"><SignaturePad v-model="signature" /></div>
</template>
