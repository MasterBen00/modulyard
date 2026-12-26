<script setup lang="ts">
import type { DropdownMenuItem } from '@nuxt/ui'
import { computed, ref } from 'vue'
import { put, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import { me } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt, toast } from '../../core/ui/toast'
import { api, emojis, linkTo, shortWhen, time, type Message } from './chat'
import Composer from './Composer.vue'
import { mayTranslate, translation } from './translate'
import MakeDialog from './MakeDialog.vue'
import MarkedText from './MarkedText'
import MessageCards from './MessageCards.vue'
import MessageFiles from './MessageFiles.vue'
import MessagePoll from './MessagePoll.vue'

/** @prop follows it comes right after another of the same person; @prop active its buttons can be reached with the Tab key */
const props = defineProps<{ message: Message; follows?: boolean; active?: boolean; mayChange: boolean; mayPin: boolean; mayAnswer: boolean; inThread?: boolean; marked?: boolean; everyone?: boolean }>()
const emit = defineEmits<{ thread: []; changed: [message: Message]; unread: [] }>()
const editing = defineModel<boolean>('editing', { default: false })
const mine = computed(() => props.message.personId === me.value?.userId)
const asking = ref(false)
const making = ref(false)
const picking = ref(false)
const tab = computed(() => (props.active ? 0 : -1))
const names = computed(() => props.message.mentions.map((p) => p.name))

async function react(emoji: string) {
  picking.value = false
  await attempt(() => put(`${api}/messages/${props.message.id}/reactions`, { emoji, on: !props.message.reactions.some((r) => r.emoji === emoji && r.mine) }))
}
const save = () => attempt(async () => {
  await put(`${api}/messages/${props.message.id}/saved`, { on: !props.message.saved })
  emit('changed', { ...props.message, saved: !props.message.saved })
}, props.message.saved ? 'Not saved any more' : 'Saved for later')
const pin = () => attempt(() => put(`${api}/messages/${props.message.id}/pinned`, { on: !props.message.pinned }), props.message.pinned ? 'Not pinned any more' : 'Pinned')
const copy = (text: string, done: string) => attempt(() => navigator.clipboard.writeText(text), done)
async function drop() {
  if (await attempt(() => remove(`${api}/messages/${props.message.id}`))) asking.value = false
}
function changed(message?: Message) {
  editing.value = false
  if (message) emit('changed', message)
}
const more = computed<DropdownMenuItem[][]>(() => [
  [
    ...(props.mayAnswer && !props.inThread ? [{ label: 'Answer in a thread', icon: 'i-lucide-message-square-reply', onSelect: () => emit('thread') }] : []),
    ...(props.mayChange ? [{ label: 'React', icon: 'i-lucide-smile-plus', children: [emojis.map((e) => ({ label: e, onSelect: () => void react(e) }))] }] : []),
    { label: props.message.saved ? 'Take from saved' : 'Save for later', icon: 'i-lucide-bookmark', onSelect: () => void save() },
    ...(props.mayPin ? [{ label: props.message.pinned ? 'Unpin' : 'Pin', icon: 'i-lucide-pin', onSelect: () => void pin() }] : []),
    ...(!props.inThread && props.mayChange && !mine.value ? [{ label: 'Mark as unread', icon: 'i-lucide-mail', onSelect: () => emit('unread') }] : []),
  ],
  [
    ...(props.mayChange ? [{ label: 'Turn into…', icon: 'i-lucide-square-check', onSelect: () => void (making.value = true) }] : []),
    ...(props.message.text ? [{ label: 'Copy text', icon: 'i-lucide-copy', onSelect: () => void copy(props.message.text, 'Text copied') }] : []),
    ...(props.message.text && mayTranslate.value ? [{ label: 'Translate', icon: 'i-lucide-languages', onSelect: () => void translate() }] : []),
    { label: 'Copy link', icon: 'i-lucide-link', onSelect: () => void copy(`${location.origin}/chat/${props.message.channelId}?m=${linkTo(props.message).query.m}`, 'Link copied. It opens only for people in this chat.') },
  ],
  ...(mine.value && props.mayChange ? [[
    { label: 'Edit', icon: 'i-lucide-pencil', onSelect: () => void (editing.value = true) },
    { label: 'Delete', icon: 'i-lucide-trash-2', color: 'error' as const, onSelect: () => void (asking.value = true) },
  ]] : []),
])
const translated = ref<{ text: string; language: string } | null>(null)
const translating = ref(false)
async function translate() {
  translating.value = true
  await attempt(async () => (translated.value = await translation(props.message.id)))
  translating.value = false
}
const whoReacted = (r: Message['reactions'][number]) => `${r.people.join(', ')}${r.count > r.people.length ? ` and ${r.count - r.people.length} more` : ''}`
const explain = () => toast('This message was changed after it was sent.')
</script>

<template>
  <article :id="`m-${message.id}`" :tabindex="tab" class="group relative flex gap-3 rounded-lg px-2 transition-colors hover:bg-raised/50" :class="[follows ? 'py-0.5' : 'pt-2 pb-0.5', marked && 'bg-brand/10']" :aria-label="`${message.person}, ${formatMoment(message.at)}`">
    <span class="w-8 shrink-0"><UAvatar v-if="!follows" :alt="message.person" size="md" /><time v-else :datetime="message.at" class="hidden pt-0.5 text-right text-[11px] text-quiet tabular-nums group-hover:block">{{ time(message.at) }}</time></span>
    <div class="min-w-0 flex-1 text-sm leading-relaxed">
      <p v-if="!follows" class="flex flex-wrap items-baseline gap-x-2"><span class="font-semibold">{{ message.person }}</span><span v-if="message.bot" class="rounded border border-line px-1 text-[10px] text-quiet">Bot</span><time :datetime="message.at" class="text-xs text-quiet" :title="formatMoment(message.at)">{{ time(message.at) }}</time></p>
      <p v-if="message.deleted" class="text-quiet italic">Message deleted</p>
      <Composer v-else-if="editing" class="my-1" :channel="message.channelId" :editing="message" :everyone placeholder="Change message" @done="changed" />
      <template v-else>
        <div v-if="message.text" class="break-words"><MarkedText :text="message.text" :names /></div>
        <div v-if="translating || translated" class="mt-1 border-l-2 border-line pl-3" aria-live="polite"><p v-if="translating" class="text-quiet">Translating…</p><template v-else-if="translated"><div class="break-words"><MarkedText :text="translated.text" :names /></div><p class="text-xs text-quiet">{{ translated.language }}, by AI. Only you see this. <button type="button" class="link" @click="translated = null">Hide</button></p></template></div>
        <MessagePoll v-if="message.poll" :message :mine :may-change="mayChange" :tab @changed="(m) => emit('changed', m)" />
        <MessageFiles v-if="message.files.length" :files="message.files" />
        <MessageCards v-if="message.links" :message="message.id" :count="message.links" />
      </template>
      <p v-if="!message.deleted && (message.edited || message.pinned || message.saved)" class="flex items-center gap-2.5 text-xs text-quiet">
        <button v-if="message.edited" type="button" :tabindex="tab" class="hover:underline" @click="explain">edited</button>
        <span v-if="message.pinned" class="flex items-center gap-1"><UIcon name="i-lucide-pin" class="size-3" />Pinned</span>
        <span v-if="message.saved" class="flex items-center gap-1"><UIcon name="i-lucide-bookmark" class="size-3" />Saved</span>
      </p>
      <ul v-if="message.reactions.length" class="mt-1 flex flex-wrap gap-1" aria-label="Reactions">
        <li v-for="r in message.reactions" :key="r.emoji"><button type="button" :tabindex="tab" :disabled="!mayChange" class="flex h-6 items-center gap-1 rounded-full border px-2 text-xs" :class="r.mine ? 'border-brand bg-brand/10 text-brand' : 'border-line bg-panel text-quiet'" :aria-pressed="r.mine" :title="whoReacted(r)" :aria-label="`${r.emoji} ${r.count}: ${whoReacted(r)}`" @click="react(r.emoji)">{{ r.emoji }} <span class="tabular-nums">{{ r.count }}</span></button></li>
      </ul>
      <button v-if="message.replies && !inThread" type="button" :tabindex="tab" class="link mt-1 flex items-center gap-1.5 text-xs" @click="emit('thread')"><UIcon name="i-lucide-message-square-text" class="size-3.5" />{{ message.replies }} {{ message.replies === 1 ? 'answer' : 'answers' }}<span class="font-normal text-quiet">last {{ shortWhen(message.lastReplyAt!) }}</span></button>
    </div>
    <div v-if="!message.deleted && !editing" class="absolute -top-3 right-2 flex rounded-lg border border-line bg-panel p-0.5 opacity-0 shadow-sm group-hover:opacity-100 group-focus-within:opacity-100 has-data-[state=open]:opacity-100 pointer-coarse:static pointer-coarse:-mr-2 pointer-coarse:self-start pointer-coarse:border-0 pointer-coarse:bg-transparent pointer-coarse:p-0 pointer-coarse:opacity-60 pointer-coarse:shadow-none">
      <template v-if="mayChange">
        <UPopover v-model:open="picking" class="pointer-coarse:hidden"><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-smile-plus" :tabindex="tab" aria-label="React" title="React" />
          <template #content><div class="flex gap-0.5 p-1"><button v-for="e in emojis" :key="e" type="button" class="grid size-9 place-items-center rounded-md text-lg hover:bg-raised" :aria-label="`React with ${e}`" @click="react(e)">{{ e }}</button></div></template>
        </UPopover>
      </template>
      <UButton v-if="mayAnswer && !inThread" class="pointer-coarse:hidden" size="xs" color="neutral" variant="ghost" icon="i-lucide-message-square-reply" :tabindex="tab" aria-label="Answer in a thread" title="Answer in a thread" @click="emit('thread')" />
      <UDropdownMenu :items="more" :content="{ align: 'end' }"><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-ellipsis" :tabindex="tab" aria-label="More for this message" title="More" /></UDropdownMenu>
    </div>
    <ModalDialog v-if="asking" title="Delete this message?" @close="asking = false"><p class="mb-4 text-sm text-quiet">Its text and files are gone for everyone. “Message deleted” stays in its place.</p><UButton color="error" @click="drop">Delete message</UButton></ModalDialog>
    <MakeDialog v-if="making" :message @close="making = false" />
  </article>
</template>
