<script setup lang="ts">
import { computed } from 'vue'
import NamedLink from '../../core/records/NamedLink.vue'
import FormField from '../../core/ui/FormField.vue'
import { freshItem, kinds, moved, type Block } from './blocks'
import PicturePick from './PicturePick.vue'
import WordsInput from './WordsInput.vue'

/** What can be changed in one block. */
const props = defineProps<{ block: Block; at: number; fields: Record<string, string> }>()
const about = computed(() => kinds[props.block.kind])
const wrong = (name: string) => props.fields[`blocks.${props.at}.${name}`]
const name = (part: 'title' | 'text' | 'picture' | 'button', usual: string) => about.value.names?.[part] ?? usual
const over = computed(() => !!props.block.until && new Date(props.block.until).getTime() < Date.now())
const shift = (from: number, to: number) => { props.block.items = moved(props.block.items, from, to) }
</script>

<template>
  <div class="space-y-4">
    <FormField v-if="about.looks" v-slot="x" :label="['PRODUCTS', 'OFFERS'].includes(block.kind) ? 'Which ones' : 'Look'"><select :id="x.id" v-model="block.look" class="input"><option v-for="(title, look) in about.looks" :key="look" :value="look">{{ title }}</option></select></FormField>
    <p v-if="block.kind === 'OFFERS'" class="text-sm text-quiet">It shows what is open to customers in that part of the app, with a button to go on. Nothing shows until their page is switched on there.</p>
    <template v-if="['PRODUCTS', 'CATEGORIES'].includes(block.kind)">
      <FormField v-if="block.look === 'CATEGORY'" v-slot="x" label="Category" :error="wrong('category')"><NamedLink :id="x.id" v-model="block.category" link-to="catalogue.category" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="At most"><input :id="x.id" v-model.number="block.most" type="number" min="1" max="24" class="input max-w-24" /></FormField>
    </template>
    <template v-for="part in about.parts" :key="part">
      <FormField v-if="part === 'title'" v-slot="x" :label="name('title', 'Heading')"><input :id="x.id" v-model="block.title" class="input" maxlength="200" /></FormField>
      <WordsInput v-else-if="part === 'text'" v-model="block.text" :label="name('text', 'Text')" :short="block.kind !== 'TEXT'" />
      <template v-else-if="part === 'picture'">
        <p v-if="about.names?.picture" class="text-sm font-medium">{{ about.names.picture }}</p>
        <PicturePick v-model="block.picture" />
        <FormField v-if="block.picture" v-slot="x" label="What is in the picture" help="Read out to people who cannot see it. Leave it empty if the picture is only decoration."><input :id="x.id" v-model="block.about" class="input" maxlength="300" :aria-describedby="x.describedby" /></FormField>
      </template>
      <FormField v-else-if="part === 'video'" v-slot="x" label="Address of the video" :error="wrong('to')" help="From YouTube or Vimeo. It is loaded only when a visitor presses play."><input :id="x.id" v-model="block.to" class="input" placeholder="https://www.youtube.com/watch?v=…" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-else-if="part === 'until'" v-slot="x" label="Ends on" :error="wrong('until')" :help="over ? 'This has passed, so visitors do not see the block.' : 'By the clock of your company. After it, the block is gone.'"><input :id="x.id" v-model="block.until" type="datetime-local" class="input max-w-64" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div v-else class="grid gap-4 min-[420px]:grid-cols-2">
        <FormField v-slot="x" label="Words on the button"><input :id="x.id" v-model="block.button" class="input" maxlength="60" /></FormField>
        <FormField v-slot="x" label="Button goes to" :error="wrong('to')"><input :id="x.id" v-model="block.to" class="input" placeholder="/about" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      </div>
    </template>
    <template v-if="about.items">
      <fieldset v-for="(item, i) in block.items" :key="i" class="space-y-3 rounded-md border border-line p-3">
        <legend class="px-1 text-sm font-medium">{{ about.items.one }} {{ i + 1 }}</legend>
        <PicturePick v-if="about.items.picture" v-model="item.picture" />
        <FormField v-if="item.picture" v-slot="x" label="What is in the picture"><input :id="x.id" v-model="item.about" class="input" maxlength="300" /></FormField>
        <FormField v-slot="x" :label="about.items.title"><input :id="x.id" v-model="item.title" class="input" maxlength="200" /></FormField>
        <WordsInput v-if="about.items.text" v-model="item.text" :label="about.items.text" short />
        <FormField v-if="about.items.to" v-slot="x" label="Link" :error="wrong(`items.${i}.to`)"><input :id="x.id" v-model="item.to" class="input" placeholder="/about" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <div class="flex gap-1">
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :disabled="!i" :aria-label="`Move ${about.items.one.toLowerCase()} ${i + 1} up`" @click="shift(i, i - 1)" />
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :disabled="i === block.items.length - 1" :aria-label="`Move ${about.items.one.toLowerCase()} ${i + 1} down`" @click="shift(i, i + 1)" />
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${about.items.one.toLowerCase()} ${i + 1}`" @click="block.items.splice(i, 1)" />
        </div>
      </fieldset>
      <UButton v-if="block.items.length < 30" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" @click="block.items.push(freshItem())">Add {{ about.items.one.toLowerCase() }}</UButton>
    </template>
    <FormField v-if="block.kind === 'FORM'" v-slot="x" label="Words on the button"><input :id="x.id" v-model="block.button" class="input max-w-48" maxlength="60" placeholder="Send" /></FormField>
  </div>
</template>
