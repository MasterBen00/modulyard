<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { contrast, file, variables, type Look } from '../../core/look'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import Buttons from './examples/01 Buttons.vue'
import Fields from './examples/02 Fields.vue'
import Table from './examples/08 Table.vue'

const look = ref<Look>({ color: '#0b6cff', corners: 0.25, flat: false, grey: 'plain' })
const trying = ref(false)
const made = computed(() => variables(look.value))
const shades = computed(() => Object.entries(made.value.all).filter(([name]) => name.startsWith('--color-')).map(([name, color]) => ({ name: name.split('-').at(-1)!, color })))
const moved = computed(() => made.value.all['--color-yard-600'] !== look.value.color.toLowerCase())
const text = computed(() => file(look.value))

// The whole app wears it while this page is open.
const sheet = document.head.appendChild(document.createElement('style'))
const css = (all: Record<string, string>) => Object.entries(all).map(([name, value]) => `${name}:${value}`).join(';')
watch([made, trying], () => (sheet.textContent = trying.value ? `:root:root{${css(made.value.all)}}:root.dark.dark{${css(made.value.dark)}}` : ''), { immediate: true })
onUnmounted(() => sheet.remove())
const copy = () => attempt(() => navigator.clipboard.writeText(text.value), 'Copied')
function change(part: Partial<Look>) {
  look.value = { ...look.value, ...part }
  trying.value = true
}
</script>

<template>
  <PageHeader title="Theme builder" note="Choose a colour, and see the whole app in it. Nobody else sees this.">
    <UButton v-if="trying" color="neutral" variant="outline" @click="trying = false">Back to the look of now</UButton>
  </PageHeader>
  <div class="grid gap-6 lg:grid-cols-[20rem_minmax(0,1fr)] lg:items-start">
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Choices">
      <FormField v-slot="f" label="Main colour" :help="moved ? 'White text cannot be read well on this colour, or it is too pale for text. Buttons and links get the nearest shade that works.' : 'Buttons and links use exactly this colour.'">
        <input :id="f.id" type="color" class="h-10 w-24 cursor-pointer rounded-lg border border-edge bg-panel p-1" :value="look.color" :aria-describedby="f.describedby" @input="change({ color: ($event.target as HTMLInputElement).value })" />
      </FormField>
      <FormField v-slot="f" label="Corners">
        <select :id="f.id" class="input" :value="look.corners" @change="change({ corners: Number(($event.target as HTMLSelectElement).value) })"><option :value="0">Square</option><option :value="0.25">Soft</option><option :value="0.375">Round</option></select>
      </FormField>
      <FormField v-slot="f" label="Greys">
        <select :id="f.id" class="input" :value="look.grey" @change="change({ grey: ($event.target as HTMLSelectElement).value as Look['grey'] })"><option value="plain">Plain</option><option value="tinted">A little of the main colour</option></select>
      </FormField>
      <label class="flex items-center gap-2.5 text-sm"><input type="checkbox" :checked="look.flat" @change="change({ flat: ($event.target as HTMLInputElement).checked })" />Flat buttons</label>
    </section>

    <div class="min-w-0 space-y-6">
      <section class="panel space-y-5 p-5 sm:p-6" aria-label="Shades">
        <h2 class="font-semibold">Shades</h2>
        <ul class="grid grid-cols-4 gap-2 text-xs sm:grid-cols-11">
          <li v-for="s in shades" :key="s.name"><span class="block h-10 rounded-md border border-line" :style="{ background: s.color }" /><span class="mt-1 block text-quiet">{{ s.name }}</span></li>
        </ul>
        <dl class="grid gap-3 text-sm sm:grid-cols-2">
          <div><dt class="text-quiet">White text on a button</dt><dd>{{ contrast(made.all['--button-from']!, '#ffffff').toFixed(1) }} to 1</dd></div>
          <div><dt class="text-quiet">A link in the dark</dt><dd>{{ contrast(made.all['--color-yard-400']!, made.dark['--panel']!).toFixed(1) }} to 1</dd></div>
        </dl>
        <p class="text-sm text-quiet">Text is easy to read from 4.5 to 1 on. The shades are chosen so that this is always kept.</p>
      </section>
      <section class="panel space-y-6 p-5 sm:p-6" aria-label="How it looks"><h2 class="font-semibold">How it looks</h2><Buttons /><Fields /><Table /></section>
      <section class="panel" aria-label="Keep it">
        <div class="p-5 sm:p-6">
          <h2 class="font-semibold">Keep it</h2>
          <p class="mt-1 text-sm text-quiet">Put this in the file <code>web/src/core/look.css</code> of your app and build it again. The colour on emails and papers is the brand colour of each company, under Settings, Company.</p>
          <UButton class="mt-4" icon="i-lucide-copy" @click="copy">Copy the file</UButton>
        </div>
        <pre class="max-h-80 overflow-auto border-t border-line bg-raised/50 p-5 text-xs leading-relaxed sm:p-6" tabindex="0"><code>{{ text }}</code></pre>
      </section>
    </div>
  </div>
</template>
