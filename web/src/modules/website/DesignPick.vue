<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { choices, chosen, designs, dressed, letters, type Design, type Look } from './designs'

/** The look of a website with a picture of it, before anything is saved. */
const props = withDefaults(defineProps<{ fields: Record<string, string>; preview?: string }>(), { preview: '/api/website/settings/preview' })
const look = defineModel<Look>({ required: true })
const html = ref('')
const trouble = ref('')
const phone = ref(false)
const now = computed(() => { const { design, color, font, corners, look: light, logo, looks } = look.value; return JSON.stringify({ design, color, font, corners, look: light, logo, looks }) })
let timer = 0
let turn = 0
async function draw() {
  const mine = ++turn
  try {
    const seen = await post<{ html: string }>(props.preview, JSON.parse(now.value))
    if (mine !== turn) return
    html.value = seen.html
    trouble.value = ''
  } catch (e) { if (mine === turn) trouble.value = (e as Error).message }
}
watch(now, () => { clearTimeout(timer); timer = window.setTimeout(draw, html.value ? 300 : 0) }, { immediate: true })
onBeforeUnmount(() => clearTimeout(timer))
const choose = (d: Design) => { Object.assign(look.value, dressed(look.value, d)) }
</script>

<template>
  <div class="space-y-5">
    <fieldset>
      <legend class="mb-1.5 text-sm font-medium">Design</legend>
      <div class="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
        <label v-for="d in designs" :key="d.id" class="flex cursor-pointer items-start gap-2.5 rounded-lg border p-3 text-sm" :class="look.design === d.id ? 'border-brand bg-raised' : 'border-line hover:bg-raised'">
          <input type="radio" name="design" class="mt-0.5" :value="d.id" :checked="look.design === d.id" @change="choose(d)" />
          <span><span class="flex items-center gap-2 font-medium"><span class="size-3 shrink-0 rounded-full" :style="{ background: d.color }" aria-hidden="true" />{{ d.title }}</span><span class="block text-quiet">{{ d.about }}</span></span>
        </label>
      </div>
      <p class="mt-2 text-sm text-quiet">A design also sets the colour, letters and corners that suit it. Change anything below.</p>
    </fieldset>
    <p v-if="trouble" role="alert" class="text-sm text-bad">{{ trouble }}</p>
    <div v-if="html">
      <div class="mb-2 flex gap-1" role="group" aria-label="Show it on">
        <UButton v-for="small in [false, true]" :key="String(small)" size="sm" color="neutral" :variant="phone === small ? 'soft' : 'ghost'" :icon="small ? 'i-lucide-smartphone' : 'i-lucide-monitor'" :aria-pressed="phone === small" @click="phone = small">{{ small ? 'Phone' : 'Computer' }}</UButton>
      </div>
      <!-- For a computer it is drawn twice as large and shown at half size. -->
      <div class="h-96 overflow-hidden rounded-lg border border-line bg-raised"><iframe title="Preview of the look" :srcdoc="html" sandbox="allow-same-origin" class="bg-white" :class="phone ? 'mx-auto block h-full w-full max-w-[375px]' : 'h-[48rem] w-[200%] max-w-none origin-top-left scale-50'" /></div>
      <p class="mt-1.5 text-sm text-quiet">Your first page with this look. Visitors see it after you save.</p>
    </div>
    <div class="grid gap-5 sm:grid-cols-2 lg:grid-cols-4">
      <FormField v-slot="x" label="Colour" :error="fields.color"><input :id="x.id" v-model="look.color" type="color" class="h-9 w-full cursor-pointer rounded-md border border-line bg-panel p-1" /></FormField>
      <FormField v-slot="x" label="Letters" :error="fields.font"><select :id="x.id" v-model="look.font" class="input"><option v-for="(title, name) in letters" :key="name" :value="name">{{ title }}</option></select></FormField>
      <FormField v-slot="x" label="Corners" :error="fields.corners"><select :id="x.id" v-model="look.corners" class="input"><option value="SQUARE">Square</option><option value="SOFT">Soft</option><option value="ROUND">Round</option></select></FormField>
      <FormField v-slot="x" label="Light or dark" :error="fields.look"><select :id="x.id" v-model="look.look" class="input"><option value="LIGHT">Light</option><option value="DARK">Dark</option><option value="DEVICE">As the visitor's device is set</option></select></FormField>
    </div>
    <div class="grid gap-5 sm:grid-cols-2">
      <FormField v-slot="x" label="News above everything" help="One line on every page, such as Free delivery this week."><input :id="x.id" v-model="look.looks.news" class="input" maxlength="160" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="News leads to" :error="fields['looks.newsTo']"><input :id="x.id" v-model="look.looks.newsTo" class="input" placeholder="/shop" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    </div>
    <details class="rounded-lg border border-line">
      <summary class="cursor-pointer px-4 py-3 text-sm font-medium">More about the look <span v-if="chosen(look)" class="font-normal text-quiet">{{ chosen(look) }} changed</span></summary>
      <div class="space-y-5 border-t border-line p-4">
        <div class="grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
          <FormField v-for="c in choices" :key="c.name" v-slot="x" :label="c.label" :error="fields[`looks.${c.name}`]"><select :id="x.id" v-model="look.looks[c.name]" class="input"><option :value="null">As the design has it</option><option v-for="(title, name) in c.options" :key="name" :value="name">{{ title }}</option></select></FormField>
        </div>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="look.looks.loose" type="checkbox" class="mt-0.5" /><span>The bar at the top goes away when somebody scrolls down</span></label>
        <label class="flex items-start gap-2.5 text-sm"><input v-model="look.looks.still" type="checkbox" class="mt-0.5" /><span>Nothing moves on the pages</span></label>
      </div>
    </details>
  </div>
</template>
