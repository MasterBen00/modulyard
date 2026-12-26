<script setup lang="ts">
import { computed, ref } from 'vue'
import { put } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { api, type Message } from './chat'

const props = defineProps<{ message: Message; mine: boolean; mayChange: boolean; tab: number }>()
const emit = defineEmits<{ changed: [message: Message] }>()
const poll = computed(() => props.message.poll!)
const busy = ref(false)
const share = (votes: number) => (poll.value.voters ? Math.round((votes * 100) / poll.value.voters) : 0)
const done = computed(() => poll.value.options.filter((o) => o.votes).length)
/** One after the other: a second click while the first is on its way counts too. */
let last: Promise<unknown> = Promise.resolve()
let waiting = 0
function send(path: string, body: object) {
  busy.value = true
  waiting++
  last = last.then(() => attempt(async () => emit('changed', await put<Message>(`${api}/messages/${props.message.id}/${path}`, body)))).then(() => { busy.value = --waiting > 0 })
}
const on = (o: NonNullable<Message['poll']>['options'][number]) => (poll.value.kind === 'LIST' ? o.votes > 0 : o.mine)
</script>

<template>
  <fieldset class="my-1.5 max-w-md space-y-1.5 rounded-xl border border-line bg-panel p-3" :disabled="!mayChange || poll.closed">
    <legend class="sr-only">{{ message.text }}</legend>
    <label v-for="o in poll.options" :key="o.id" class="relative block overflow-hidden rounded-lg border border-line px-3 py-2" :class="!poll.closed && mayChange && 'cursor-pointer hover:border-edge'">
      <span v-if="poll.kind === 'POLL'" class="absolute inset-y-0 left-0 bg-brand/10" :style="{ width: `${share(o.votes)}%` }" aria-hidden="true" />
      <span class="relative flex items-center gap-2.5">
        <input type="checkbox" class="size-4 shrink-0 accent-brand" :class="poll.kind === 'POLL' && !poll.many && 'rounded-full'" :tabindex="tab" :checked="on(o)" @click.prevent="send('vote', { option: o.id, on: !on(o) })" />
        <span class="min-w-0 flex-1 break-words" :class="poll.kind === 'LIST' && o.votes > 0 && 'text-quiet line-through'">{{ o.text }}</span>
        <span v-if="poll.kind === 'POLL'" class="text-xs text-quiet tabular-nums">{{ o.votes }}<span class="sr-only"> {{ o.votes === 1 ? 'vote' : 'votes' }}</span></span>
      </span>
      <span v-if="o.people.length" class="relative mt-0.5 block pl-6.5 text-xs text-quiet">{{ o.people.join(', ') }}{{ o.votes > o.people.length ? ` and ${o.votes - o.people.length} more` : '' }}</span>
    </label>
    <p class="flex flex-wrap items-center gap-x-3 text-xs text-quiet">
      <span v-if="poll.kind === 'POLL'">{{ poll.voters }} {{ poll.voters === 1 ? 'person' : 'people' }} voted{{ poll.many ? ', more than one answer' : '' }}{{ poll.secret ? ', names are not shown' : '' }}</span>
      <span v-else>{{ done }} of {{ poll.options.length }} done</span>
      <span v-if="poll.closed" class="font-medium">Closed</span>
      <button v-if="mine" type="button" :tabindex="tab" class="link" @click="send('closed', { closed: !poll.closed })">{{ poll.closed ? 'Open again' : 'Close' }}</button>
    </p>
  </fieldset>
</template>
