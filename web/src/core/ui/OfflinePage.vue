<script setup lang="ts" generic="Known extends object, Job">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import type { offlineWork } from '../offlineWork'

/** The frame of a phone page that also works without a connection: what it says, what still waits, and what was refused. */
const props = defineProps<{ title: string; note?: string; work: ReturnType<typeof offlineWork<Known, Job>>; back?: boolean }>()
const emit = defineEmits<{ back: [] }>()
const { phase, shown, refused, waiting, online, signedOut, readyOffline, loadProblem, refresh, again, forget } = props.work
onMounted(() => {
  document.title = props.title
  void props.work.open()
})
onBeforeUnmount(props.work.close)
const status = computed(() => (signedOut.value ? 'Sign in again' : online.value ? (waiting.value ? 'Sending' : 'Up to date') : 'No connection'))
</script>

<template>
  <div class="mx-auto flex min-h-dvh w-full max-w-xl flex-col">
    <header class="sticky top-0 z-10 flex items-center justify-between gap-3 border-b border-line bg-panel px-4 py-2.5">
      <div class="flex min-w-0 items-center gap-2">
        <UButton v-if="back" color="neutral" variant="ghost" icon="i-lucide-arrow-left" class="min-h-11" aria-label="Back to the list" @click="emit('back')" /><UButton v-else to="/" color="neutral" variant="ghost" icon="i-lucide-house" class="min-h-11" aria-label="Home" />
        <div class="min-w-0"><h1 class="truncate font-semibold">{{ title }}</h1><p v-if="note" class="truncate text-xs text-quiet">{{ note }}</p></div>
      </div>
      <button type="button" class="flex min-h-11 shrink-0 items-center gap-1.5 rounded-lg px-2 text-sm" :class="online && !signedOut ? 'text-quiet' : 'font-medium text-warning'" @click="refresh()"><UIcon :name="online ? 'i-lucide-cloud-check' : 'i-lucide-cloud-off'" class="size-5" />{{ status }}<span v-if="waiting"> ({{ waiting }})</span></button>
    </header>
    <main class="flex-1 space-y-4 p-4 pb-28">
      <p v-if="phase === 'failed'" role="alert" class="panel p-5 text-bad">This browser cannot keep your work on this phone. Use a normal window, not a private one.</p>
      <div v-else-if="phase === 'other'" class="panel p-6"><h2 class="font-semibold">This is open in another tab</h2><p class="mt-1 text-sm text-quiet">Close it there, then load this page again.</p></div>
      <USkeleton v-else-if="phase === 'loading' && !shown" class="h-80 rounded-xl" aria-label="Loading" />
      <p v-else-if="!shown" role="alert" class="panel p-5 text-sm">{{ loadProblem || 'There is no connection, and your work is not on this phone yet.' }}</p>
      <template v-else>
        <p v-if="signedOut" class="panel p-4 text-sm">You are signed out. Everything you do is kept on this phone. <a class="link" :href="`/sign-in?next=${work.page}`">Sign in</a> to send it.</p>
        <section v-if="refused.length" class="panel border-bad/50 p-4" aria-label="Not accepted">
          <h2 class="font-semibold text-bad">This was not accepted</h2>
          <ul class="mt-2 divide-y divide-line text-sm"><li v-for="u in refused" :key="u.at" class="py-3"><p class="font-medium break-words">{{ u.title }}</p><p class="text-quiet">{{ u.problem }}</p><div class="mt-2 flex gap-2"><UButton color="neutral" variant="outline" class="min-h-11" @click="again(u)">Send again</UButton><UButton color="neutral" variant="ghost" class="min-h-11" @click="forget(u)">Throw away</UButton></div></li></ul>
        </section>
        <slot :known="shown" />
        <p v-if="!back" class="text-center text-xs text-quiet">{{ readyOffline ? 'This page also opens without a connection.' : 'Keep this page open while you have no connection.' }}</p>
      </template>
    </main>
    <slot name="foot" />
  </div>
</template>
