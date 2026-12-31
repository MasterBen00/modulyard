<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { loadSession, me, type CompanySettings } from '../../../core/session'
import FileButton from '../../../core/ui/FileButton.vue'
import FormField from '../../../core/ui/FormField.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import { countries, currencies, timeZones } from '../account/places'

const props = defineProps<{ finish?: boolean }>()
const emit = defineEmits<{ saved: [] }>()
const form = reactive<CompanySettings>({ ...me.value!.company!, modulesOff: [...me.value!.company!.modulesOff] })
const { busy, problem, fields, submit } = useForm()
const months = Array.from({ length: 12 }, (_, i) => new Intl.DateTimeFormat('en', { month: 'long' }).format(new Date(2026, i, 1)))
const modules = useQuery({ queryKey: ['modules'], queryFn: () => get<{ key: string; title: string; alwaysOn: boolean }[]>('/api/company/modules') })

async function save() {
  const { hasLogo: _, ...company } = form
  if (!(await submit(async () => Object.assign(form, await put('/api/company', props.finish ? { ...company, setupDone: true } : company))))) return
  await loadSession()
  toast('Saved')
  emit('saved')
}
const toggle = (key: string) => (form.modulesOff = form.modulesOff.includes(key) ? form.modulesOff.filter((k) => k !== key) : [...form.modulesOff, key])
async function afterLogo(work: () => Promise<unknown>) {
  if (!(await attempt(work, 'Logo saved'))) return
  await loadSession()
  Object.assign(form, { version: me.value!.company!.version, hasLogo: me.value!.company!.hasLogo })
}
async function pickLogo(event: Event) {
  const input = event.target as HTMLInputElement
  if (!input.files?.[0]) return
  const body = new FormData()
  body.append('file', input.files[0])
  await afterLogo(() => post('/api/company/logo', body))
  input.value = ''
}
</script>

<template>
  <form class="panel max-w-5xl divide-y divide-line" novalidate @submit.prevent="save">
    <p v-if="problem" role="alert" class="px-6 py-4 text-sm text-bad">{{ fields.modulesOff ?? problem }}</p>
    <section class="grid gap-5 p-6 md:grid-cols-[14rem_minmax(0,1fr)]">
      <h2 class="font-semibold">Basics</h2>
      <div class="grid items-start gap-5 sm:grid-cols-2">
      <div class="sm:col-span-2"><TextField v-model="form.name" label="Company name" maxlength="160" :error="fields.name" /></div>
      <FormField v-slot="f" label="Country" :error="fields.countryCode"><select :id="f.id" v-model="form.countryCode" class="input"><option v-for="c in countries" :key="c.code" :value="c.code">{{ c.name }}</option></select></FormField>
      <FormField v-slot="f" label="Main currency" :error="fields.currencyCode"><select :id="f.id" v-model="form.currencyCode" class="input"><option v-for="c in currencies" :key="c.code" :value="c.code">{{ c.name }}</option></select></FormField>
      <FormField v-slot="f" label="Time zone" :error="fields.timeZone"><select :id="f.id" v-model="form.timeZone" class="input"><option v-if="!timeZones.includes(form.timeZone)">{{ form.timeZone }}</option><option v-for="z in timeZones" :key="z">{{ z }}</option></select></FormField>
      <FormField v-slot="f" label="Financial year starts in"><select :id="f.id" v-model.number="form.financialYearMonth" class="input"><option v-for="(m, i) in months" :key="m" :value="i + 1">{{ m }}</option></select></FormField>
      <FormField v-slot="f" label="Dates"><select :id="f.id" v-model="form.dateFormat" class="input"><option value="d MMM yyyy">31 Dec 2026</option><option value="dd/MM/yyyy">31/12/2026</option><option value="MM/dd/yyyy">12/31/2026</option><option value="yyyy-MM-dd">2026-12-31</option></select></FormField>
      <FormField v-slot="f" label="Large numbers"><select :id="f.id" v-model="form.numberFormat" class="input"><option value="standard">12,345,678</option><option value="south_asian">1,23,45,678</option></select></FormField>
    </div>
    </section>
    <section class="grid gap-5 p-6 md:grid-cols-[14rem_minmax(0,1fr)]">
      <h2 class="font-semibold">Look and printed documents</h2>
      <div class="grid items-start gap-5 sm:grid-cols-2">
      <div>
        <p class="mb-1 text-sm font-medium">Logo</p>
        <img v-if="form.hasLogo" :src="`/api/company/logo?v=${form.version}`" alt="Your logo" class="mb-2 max-h-16 rounded bg-white p-1" />
        <div class="flex gap-2">
          <FileButton :label="form.hasLogo ? 'Change' : 'Choose picture'" accept="image/png,image/jpeg" icon="i-lucide-image" @change="pickLogo" />
          <UButton color="neutral" variant="ghost" v-if="form.hasLogo" @click="afterLogo(() => remove('/api/company/logo'))">Remove</UButton>
        </div>
        <p class="mt-1 text-sm text-quiet">PNG or JPEG, up to 500 KB.</p>
      </div>
      <FormField v-slot="f" label="Brand colour" :error="fields.brandColor"><input :id="f.id" v-model="form.brandColor" type="color" class="h-9 w-20 rounded-md border border-edge" /></FormField>
      <FormField v-slot="f" label="Layout"><select :id="f.id" v-model="form.printLayout" class="input"><option value="classic">Classic</option><option value="bold">Bold heading</option><option value="compact">Compact</option></select></FormField>
      <div class="hidden sm:block" />
      <FormField v-slot="f" label="Under your name" help="Such as address, phone and registration numbers." :error="fields.printDetails"><textarea :id="f.id" v-model="form.printDetails" class="input" rows="3" maxlength="1000" /></FormField>
      <FormField v-slot="f" label="At the bottom" help="Such as bank details or a thank-you." :error="fields.printFooter"><textarea :id="f.id" v-model="form.printFooter" class="input" rows="3" maxlength="1000" /></FormField>
    </div>
    </section>
    <section v-if="modules.data.value?.some((m) => !m.alwaysOn)" class="grid gap-5 p-6 md:grid-cols-[14rem_minmax(0,1fr)]">
      <div><h2 class="font-semibold">Modules</h2><p class="mt-1 text-sm text-quiet">Turning one off hides it. Its records are kept.</p></div>
      <div>
      <label v-for="m in modules.data.value.filter((x) => !x.alwaysOn)" :key="m.key" class="flex items-center gap-3 py-1 text-sm"><input type="checkbox" class="size-4 accent-brand" :checked="!form.modulesOff.includes(m.key)" @change="toggle(m.key)" />{{ m.title }}</label>
    </div>
    </section>
    <div class="flex justify-end px-6 py-4"><UButton type="submit"  :disabled="busy">{{ finish ? 'Finish setup' : 'Save' }}</UButton></div>
  </form>
</template>
