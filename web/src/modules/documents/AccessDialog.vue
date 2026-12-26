<script setup lang="ts">
import { ref } from 'vue'
import { put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { LEVELS, useRefresh, type AccessView, type Rule } from './documents'

/** Changes the rules of one folder or document. Rules from folders above are changed there. */
const props = defineProps<{ path: string; folder: boolean; name: string; view: AccessView }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const ownOnly = ref(props.view.ownRulesOnly)
const rules = ref<Rule[]>(props.view.rules.filter((r) => !r.from).map((r) => ({ ...r })))
const kind = ref<'person' | 'role' | 'everyone'>('person')
const person = ref<string | null>(null)
const role = ref('')
const again = ref(0)
function add(rule: Rule) {
  if (!rules.value.some((r) => r.personId === rule.personId && r.roleId === rule.roleId && r.everyone === rule.everyone)) rules.value.push(rule)
}
function addPerson(option: { id: string; label: string } | null) {
  if (!option) return
  add({ personId: option.id, roleId: null, everyone: false, level: 1, name: option.label })
  person.value = null
  again.value++
}
function addRole() {
  const found = props.view.roles.find((r) => r.id === role.value)
  if (found) add({ personId: null, roleId: found.id, everyone: false, level: 1, name: found.name })
  role.value = ''
}
async function save() {
  const body = { ownRulesOnly: ownOnly.value, rules: rules.value.map(({ personId, roleId, everyone, level }) => ({ personId, roleId, everyone, level })) }
  if (!(await form.submit(() => put(props.path, body)))) return
  toast('Access changed')
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog :title="`Access to ${name}`" @close="emit('close')">
    <form class="space-y-5" novalidate @submit.prevent="save">
      <ul v-if="rules.length" class="divide-y divide-line rounded-lg border border-line text-sm" aria-label="Rules">
        <li v-for="(r, i) in rules" :key="`${r.personId}${r.roleId}${r.everyone}`" class="flex items-center gap-2 py-1.5 pr-1.5 pl-3">
          <UIcon :name="r.everyone ? 'i-lucide-globe' : r.roleId ? 'i-lucide-users' : 'i-lucide-user-round'" class="size-4 shrink-0 text-quiet" />
          <span class="min-w-0 flex-1 truncate">{{ r.name }}<span v-if="r.roleId" class="text-quiet"> (role)</span></span>
          <select v-model.number="r.level" class="input w-auto" :aria-label="`What ${r.name} can do`"><option v-for="l in LEVELS" :key="l.value" :value="l.value">{{ l.title }}</option></select>
          <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove the rule for ${r.name}`" @click="rules.splice(i, 1)" />
        </li>
      </ul>
      <p v-else class="text-sm text-quiet">No rules here yet. The owner{{ folder ? ' of the folder' : '' }} and the owners of the company always have access.</p>
      <div class="grid grid-cols-1 gap-2 sm:grid-cols-[auto_minmax(0,1fr)]">
        <select v-model="kind" class="input w-auto" aria-label="Add a rule for"><option value="person">Add a person</option><option value="role">Add a role</option><option value="everyone">Add everyone</option></select>
        <LinkInput v-if="kind === 'person'" :key="again" v-model="person" link-to="platform.member" name="Person" placeholder="Type a name" @picked="addPerson" />
        <select v-else-if="kind === 'role'" v-model="role" class="input" aria-label="Role" @change="addRole"><option value="" disabled>Choose a role</option><option v-for="r in view.roles" :key="r.id" :value="r.id">{{ r.name }}</option></select>
        <UButton v-else color="neutral" variant="outline" class="justify-center" @click="add({ personId: null, roleId: null, everyone: true, level: 1, name: 'Everyone' })">Everyone in the company</UButton>
      </div>
      <label v-if="folder" class="flex items-start gap-2.5 text-sm"><input v-model="ownOnly" type="checkbox" class="mt-0.5" /><span>Use only these rules<span class="block text-quiet">Rules of the folders above then no longer count here.</span></span></label>
      <p class="text-sm text-quiet">A rule only helps people whose role lets them see documents at all.</p>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save access</UButton>
    </form>
  </ModalDialog>
</template>
