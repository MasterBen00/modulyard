<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, watch } from 'vue'
import { can, loadSession, me } from '../../core/session'
import { countOf, homeQuery } from './chat'
import CallWindow from './CallWindow.vue'
import { hear, listen, waiting } from './live'
import { forgetDrafts } from './room'

/** Keeps the number in the menu right on every screen, and ends everything of chat at once when access ends. */
const client = useQueryClient()
const on = computed(() => can('chat.message.create') && !!me.value?.modules.includes('chat'))
const home = useQuery({ ...homeQuery, enabled: on })
watch(() => home.data.value, (data) => (waiting.value = data ? countOf(data) : 0), { immediate: true })

/** Asked for again after a change, those that are on the screen. */
const LISTS = ['home', 'threads', 'saved', 'pinned', 'files']
let stop = () => {}
let timer = 0
const refresh = () => { clearTimeout(timer); timer = window.setTimeout(() => LISTS.forEach((l) => void client.invalidateQueries({ queryKey: ['chat', l] })), 300) }
const quiet = hear(async (signal) => {
  if (signal.kind === 'ALERT') await client.invalidateQueries({ queryKey: ['notes'] })
  if (signal.kind === 'READY') await client.invalidateQueries({ queryKey: ['chat'] })
  if (signal.kind === 'CALL') await client.invalidateQueries({ queryKey: ['chat', 'call', signal.channel] })
  if (['MESSAGES', 'CHANNEL', 'LIST'].includes(signal.kind)) refresh()
  if (signal.kind === 'CLOSED') {
    stop()
    client.removeQueries({ queryKey: ['chat'] })
    forgetDrafts()
    waiting.value = 0
    // Shows what the person may still do, or the page for signing in.
    await loadSession().catch(() => {})
    if (!me.value) location.assign('/sign-in')
    else if (on.value) start()
  }
})
function start() {
  stop()
  stop = on.value ? listen(`${me.value!.userId} ${me.value!.companyId}`) : () => {}
}
watch(on, start, { immediate: true })
// Also when somebody signs out or changes to another company: the next person at this screen must not find what was typed.
onBeforeUnmount(() => { forgetDrafts(); stop(); quiet(); clearTimeout(timer); waiting.value = 0 })
</script>

<template><CallWindow v-if="on" /></template>
