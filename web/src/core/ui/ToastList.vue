<script setup lang="ts">
import { useToast } from '@nuxt/ui/composables'
import { shower } from './toast'

/** Must sit inside UApp, which draws the messages. */
const { add } = useToast()
shower.value = (title, bad) => add({ title, color: bad ? 'error' : 'success', icon: bad ? 'i-lucide-circle-alert' : 'i-lucide-circle-check', duration: bad ? 8000 : 3500 })
</script>

<template><slot /></template>
