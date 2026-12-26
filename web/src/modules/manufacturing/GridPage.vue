<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { balance, cutPlan, split } from './garment'

/** A product in all its sizes and colours: how many to make, how to cut them, and how to spread the people. */
interface Variant { id: string; choices: string[]; sold: string; list: string | null }
interface Grid { item: string; name: string; unit: string; options: { name: string; choices: string[] }[]; variants: Variant[] }
interface Task { name: string; minutes: string; rate: string | null; supplier: string | null }
const route = useRoute()
const client = useQueryClient()
const item = ref<string | null>((route.query.item as string) || null)
const name = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'size-grid', item.value]), enabled: computed(() => !!item.value), retry: false, queryFn: () => get<Grid>(`/api/manufacturing/grid/${item.value}`) })
watch(data, (d) => { if (d) name.value ||= d.name })
const many = reactive<Record<string, string>>({})
watch(item, () => { for (const k of Object.keys(many)) delete many[k] })

// The size runs along the top. It is the option with that name, or else the last one.
const across = computed(() => { const o = data.value?.options ?? []; const i = o.findIndex((x) => /size/i.test(x.name)); return i < 0 ? o.length - 1 : i })
const sizes = computed(() => data.value?.options[across.value]?.choices ?? [])
const rows = computed(() => {
  const found = new Map<string, (Variant | undefined)[]>()
  for (const v of data.value?.variants ?? []) {
    const title = v.choices.filter((_, i) => i !== across.value).join(', ')
    if (!found.has(title)) found.set(title, sizes.value.map(() => undefined))
    found.get(title)![sizes.value.indexOf(v.choices[across.value]!)] = v
  }
  return [...found].map(([title, cells]) => ({ title, cells }))
})
const count = (v?: Variant) => (v ? Math.max(0, Math.floor(Number(many[v.id] || 0)) || 0) : 0)
const total = (cells: (Variant | undefined)[]) => cells.reduce((a, v) => a + count(v), 0)
const all = computed(() => rows.value.reduce((a, r) => a + total(r.cells), 0))
const whole = ref('')
const usual = computed(() => (data.value?.variants ?? []).filter((v) => v.list))
function spread() {
  const parts = split(Math.max(0, Math.floor(Number(whole.value)) || 0), usual.value.map((v) => Number(v.sold)))
  usual.value.forEach((v, i) => { many[v.id] = String(parts[i]) })
}

const warehouse = ref<string | null>(null)
const warehouseName = ref('')
const { data: places } = useQuery({ queryKey: ['list', 'plan-warehouses'], queryFn: () => post<{ rows: { id: string; values: { name: string } }[] }>('/api/records/inventory.warehouse/find', { size: 100 }) })
watch(places, (p) => { if (!warehouse.value && p?.rows[0]) { warehouse.value = p.rows[0].id; warehouseName.value = p.rows[0].values.name } }, { immediate: true })
const dueOn = ref(today())
const forWhom = ref('')
const form = useForm()
async function make() {
  const lines = (data.value?.variants ?? []).filter((v) => count(v)).map((v) => ({ item: v.id, warehouse: warehouse.value, quantity: count(v), dueOn: dueOn.value || null, orderNumber: forWhom.value || null }))
  let made: string[] = []
  if (!(await form.submit(async () => { made = await post<string[]>('/api/manufacturing/to-make', { rows: lines }) }))) return
  toast(made.length === 1 ? 'One order planned' : `${made.length} orders planned`)
  for (const k of Object.keys(many)) delete many[k]
  await client.invalidateQueries({ queryKey: ['list'] })
}

const most = ref('6')
const high = ref('80')
const lays = computed(() => rows.value.filter((r) => total(r.cells)).map((r) => ({ title: r.title, lays: cutPlan(r.cells.map(count), Math.min(Math.max(Math.floor(Number(most.value)) || 1, 1), 30), Math.min(Math.max(Math.floor(Number(high.value)) || 1, 1), 1000)) })))
const mark = (ratio: number[]) => ratio.map((n, i) => (n ? `${n} × ${sizes.value[i]}` : '')).filter(Boolean).join(', ')

const people = ref('10')
const list = computed(() => data.value?.variants.find((v) => v.list && count(v))?.list ?? usual.value[0]?.list)
const { data: tasks } = useQuery({ queryKey: computed(() => ['list', 'list-tasks', list.value]), enabled: computed(() => !!list.value), queryFn: () => get<Task[]>(`/api/manufacturing/lists/${list.value}/tasks`) })
const line = computed(() => balance((tasks.value ?? []).map((t) => (t.supplier ? 0 : Number(t.minutes))), Math.min(Math.max(Math.floor(Number(people.value)) || 0, 0), 500)))
const slowest = computed(() => Math.max(0, ...line.value.stations.map((s) => s.minutes / s.people)))
</script>

<template>
  <PageHeader title="Sizes and colours" note="Plan one product in all its variants, cut it and spread the people." />
  <div class="space-y-6 text-sm">
    <FormField v-slot="x" label="Product" class="max-w-md" help="A product with options, such as size and colour."><LinkInput :id="x.id" :key="name ? 1 : 0" v-model="item" :label="name" link-to="catalogue.item" @picked="name = $event?.label ?? ''" /></FormField>
    <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
    <template v-if="data">
      <UEmpty v-if="!rows.length" icon="i-lucide-shirt" title="No variants yet" description="Open the product and press the button that makes its variants." />
      <form v-else class="panel space-y-4 p-5" aria-label="How many" novalidate @submit.prevent="make">
        <div class="flex flex-wrap items-end gap-3"><TextField v-model="whole" label="In all" inputmode="numeric" class="w-28" /><UButton color="neutral" variant="outline" icon="i-lucide-split" :disabled="!usual.length" @click="spread">Split like last year's sales</UButton></div>
        <div class="overflow-x-auto">
          <table class="w-full tabular-nums">
            <thead><tr class="text-quiet"><th scope="col" class="py-2 pr-3 text-left font-normal">{{ data.options.filter((_, i) => i !== across).map((o) => o.name).join(', ') }}</th><th v-for="s in sizes" :key="s" scope="col" class="px-1 py-2 text-right font-normal">{{ s }}</th><th scope="col" class="py-2 pl-3 text-right font-normal">Together</th></tr></thead>
            <tbody>
              <tr v-for="r in rows" :key="r.title" class="border-t border-line">
                <th scope="row" class="py-2 pr-3 text-left font-medium">{{ r.title || data.name }}</th>
                <td v-for="(v, i) in r.cells" :key="i" class="px-1 py-1.5 text-right"><input v-if="v?.list" v-model="many[v.id]" class="input w-16 text-right" inputmode="numeric" placeholder="0" :aria-label="`${r.title} ${sizes[i]}`" /><span v-else class="text-quiet" :title="v ? 'It has no material list in use' : 'There is no such variant'">–</span></td>
                <td class="py-2 pl-3 text-right font-medium">{{ formatNumber(total(r.cells)) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="data.variants.some((v) => !v.list)" class="text-quiet">A line means that there is no such variant, or that it has no material list in use.</p>
        <div class="grid items-start gap-4 sm:grid-cols-3">
          <FormField v-slot="x" label="Warehouse"><LinkInput :id="x.id" :key="warehouseName ? 1 : 0" v-model="warehouse" :label="warehouseName" link-to="inventory.warehouse" /></FormField>
          <TextField v-model="dueOn" label="Due" type="date" /><TextField v-model="forWhom" label="For" maxlength="200" placeholder="Customer or order" />
        </div>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" icon="i-lucide-check" :disabled="!all || !warehouse" :loading="form.busy.value">Plan {{ formatNumber(all) }} {{ data.unit }}</UButton>
      </form>

      <section v-if="all" class="panel p-5" aria-label="Cutting">
        <h2 class="font-semibold">Cutting</h2>
        <p class="text-quiet">Which sizes to put next to each other, and how many layers to cut at once.</p>
        <div class="mt-3 grid max-w-md grid-cols-2 gap-4"><TextField v-model="most" label="Pieces side by side" inputmode="numeric" /><TextField v-model="high" label="Layers at most" inputmode="numeric" /></div>
        <div v-for="c in lays" :key="c.title" class="mt-4">
          <h3 class="font-medium">{{ c.title || data.name }}</h3>
          <ol class="divide-y divide-line"><li v-for="(l, i) in c.lays" :key="i" class="flex justify-between gap-3 py-1.5"><span>{{ mark(l.ratio) }}</span><span class="shrink-0 text-quiet tabular-nums">{{ l.layers }} {{ l.layers === 1 ? 'layer' : 'layers' }}, {{ formatNumber(l.layers * l.ratio.reduce((a, b) => a + b, 0)) }} {{ data.unit }}</span></li></ol>
        </div>
      </section>

      <section v-if="tasks?.length" class="panel p-5" aria-label="The line">
        <h2 class="font-semibold">The line</h2>
        <div class="mt-3 flex flex-wrap items-end gap-x-6 gap-y-3"><TextField v-model="people" label="People" inputmode="numeric" class="w-24" /><p v-if="line.stations.length" class="pb-2">About <strong>{{ formatNumber(Math.floor(line.perHour)) }} an hour</strong>, and people are busy {{ Math.round(line.use * 100) }} % of the time.</p></div>
        <p v-if="!line.stations.length" class="mt-3 text-quiet">Enter running minutes for the steps of the material list first.</p>
        <ol v-else class="mt-3 divide-y divide-line">
          <li v-for="s in line.stations" :key="s.steps[0]" class="py-2">
            <div class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ s.steps.map((i) => tasks![i]!.name).join(' + ') }}</span><span class="shrink-0 tabular-nums" :class="s.minutes / s.people === slowest && 'font-medium text-bad'">{{ s.people }} {{ s.people === 1 ? 'person' : 'people' }}, {{ formatNumber(Math.floor((60 * s.people) / s.minutes)) }} an hour</span></div>
            <p v-if="s.steps.some((i) => tasks![i]!.rate != null)" class="text-quiet">Pays {{ formatMoney(s.steps.reduce((a, i) => a + Number(tasks![i]!.rate ?? 0), 0)) }} a piece</p>
          </li>
        </ol>
        <p v-if="line.stations.length > 1" class="mt-2 text-quiet">What is red holds up the others.</p>
      </section>
    </template>
  </div>
</template>
