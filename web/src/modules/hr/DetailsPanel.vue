<script setup lang="ts">
import { ref } from 'vue'
import { get, put } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** Private details. They are fetched only when somebody asks for them, because every look is logged. */
const props = defineProps<{ base: string; own?: boolean; kinds: { kind: string; edit: boolean }[]; looks?: string }>()
interface Look { kind: string; person: string | null; reason: string; at: string }
const all: Record<string, { title: string; fields: Record<string, string> }> = {
  PERSONAL: { title: 'Home and emergency contact', fields: { birthDate: 'Date of birth', phone: 'Private phone', email: 'Private email', address: 'Home address', bloodGroup: 'Blood group', emergencyName: 'Emergency contact', emergencyRelation: 'Who that is', emergencyPhone: 'Emergency phone' } },
  IDENTITY: { title: 'Identity', fields: { nationalId: 'National ID number', passport: 'Passport number', taxNumber: 'Tax number', other: 'Other number' } },
  BANK: { title: 'Bank', fields: { bank: 'Bank', branch: 'Branch', accountName: 'Name on the account', accountNumber: 'Account number', routingNumber: 'Routing number', wallet: 'Mobile wallet', walletNumber: 'Wallet number' } },
}
const seen = ref<Record<string, Record<string, string>>>({})
const looks = ref<Look[] | null>(null)
const editing = ref('')
const values = ref<Record<string, string>>({})
const form = useForm()
const load = async (kind: string) => { seen.value[kind] = await get<Record<string, string>>(`${props.base}/details/${kind}`) }
const show = (kind: string) => attempt(() => load(kind))
async function edit(kind: string) {
  if (!seen.value[kind] && !(await show(kind))) return
  values.value = Object.fromEntries(Object.keys(all[kind]!.fields).map((f) => [f, seen.value[kind]![f] ?? '']))
  form.problem.value = ''
  editing.value = kind
}
async function save() {
  const kind = editing.value
  if (!(await form.submit(() => put(`${props.base}/details/${kind}`, values.value)))) return
  toast('Saved')
  seen.value[kind] = Object.fromEntries(Object.entries(values.value).filter(([, v]) => v))
  editing.value = ''
}
const showLooks = () => attempt(async () => { looks.value = await get<Look[]>(props.looks!) })
const lookTitle = (kind: string) => (kind === 'SALARY' ? 'Salary' : all[kind]?.title ?? kind)
</script>

<template>
  <section class="panel p-5 text-sm" aria-label="Private details">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-lock" class="size-4 text-quiet" />Private details</h2>
    <p class="mt-1 text-quiet">{{ own ? 'Only you and people with a special permission can open these. Each look is written down.' : 'Each look is written down, and the employee can see it.' }}</p>
    <div v-for="k in kinds" :key="k.kind" class="mt-4 border-t border-line pt-4">
      <div class="flex items-center justify-between gap-2">
        <h3 class="font-medium">{{ all[k.kind]!.title }}</h3>
        <span class="flex gap-1">
          <UButton v-if="!seen[k.kind]" size="sm" color="neutral" variant="outline" :aria-label="`Show: ${all[k.kind]!.title}`" @click="show(k.kind)">Show</UButton>
          <UButton v-if="k.edit" size="sm" color="neutral" variant="outline" :aria-label="`Change: ${all[k.kind]!.title}`" @click="edit(k.kind)">Change</UButton>
        </span>
      </div>
      <template v-if="seen[k.kind]">
        <p v-if="!Object.keys(seen[k.kind]!).length" class="mt-2 text-quiet">Nothing filled in yet.</p>
        <dl v-else class="mt-2 space-y-1.5"><div v-for="(title, f) in all[k.kind]!.fields" v-show="seen[k.kind]![f]" :key="f" class="flex justify-between gap-4"><dt class="text-quiet">{{ title }}</dt><dd class="min-w-0 text-right break-words">{{ f === 'birthDate' ? formatDate(seen[k.kind]![f]) : seen[k.kind]![f] }}</dd></div></dl>
      </template>
    </div>
    <div v-if="props.looks" class="mt-4 border-t border-line pt-4">
      <UButton v-if="!looks" size="sm" color="neutral" variant="ghost" icon="i-lucide-eye" @click="showLooks">Who looked?</UButton>
      <template v-else>
        <h3 class="font-medium">Who looked</h3>
        <p v-if="!looks.length" class="mt-2 text-quiet">Nobody yet.</p>
        <ul class="mt-2 max-h-64 space-y-2 overflow-y-auto"><li v-for="(l, i) in looks" :key="i"><span class="block">{{ l.person ?? 'The system' }}: {{ lookTitle(l.kind).toLowerCase() }}</span><span class="block text-quiet">{{ l.reason }}, {{ formatMoment(l.at) }}</span></li></ul>
      </template>
    </div>
    <ModalDialog v-if="editing" :title="all[editing]!.title" @close="editing = ''">
      <form class="space-y-4" novalidate autocomplete="off" @submit.prevent="save">
        <TextField v-for="(title, f) in all[editing]!.fields" :key="f" v-model="values[f]!" :label="title" :type="f === 'birthDate' ? 'date' : 'text'" :error="form.fields.value[f]" maxlength="300" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
