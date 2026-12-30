<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { can, me } from '../../../core/session'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import { rolesQuery } from './access'

interface Member { id: string; userId: string; name: string; email: string; active: boolean; twoStepOn: boolean; roleIds: string[]; branchId: string | null; departmentId: string | null }
interface People { members: Member[]; invitations: { id: string; email: string; roleId: string; expiresAt: string }[] }
const client = useQueryClient()
const people = useQuery({ queryKey: ['people'], queryFn: () => get<People>('/api/members') })
const roles = useQuery(rolesQuery)
const manage = can('platform.members.manage')
const refresh = () => Promise.all([client.invalidateQueries({ queryKey: ['people'] }), client.invalidateQueries({ queryKey: ['roles'] })])
const roleName = (id: string) => roles.data.value?.roles.find((r) => r.id === id)?.name ?? ''

const { busy, problem, fields, submit } = useForm()
const inviting = ref(false)
const invite = reactive({ email: '', roleId: '' })
async function sendInvite() {
  if (!(await submit(() => post('/api/invitations', invite)))) return
  toast(`Invitation sent to ${invite.email}`)
  inviting.value = false
  Object.assign(invite, { email: '', roleId: '' })
  await refresh()
}
const editing = ref<Member | null>(null)
async function save() {
  const { id, active, roleIds, branchId, departmentId } = editing.value!
  if (!(await submit(() => put(`/api/members/${id}`, { active, roleIds, branchId, departmentId })))) return
  editing.value = null
  toast('Saved')
  await refresh()
}
async function drop() {
  if (!(await submit(() => remove(`/api/members/${editing.value!.id}`)))) return
  editing.value = null
  toast('Member removed')
  await refresh()
}
const withdraw = async (id: string) => { await attempt(() => remove(`/api/invitations/${id}`), 'Invitation withdrawn'); await refresh() }
const places = useQuery({ queryKey: ['places'], queryFn: async () => {
  const [branches, departments] = await Promise.all(['branch', 'department'].map((t) => get<{ id: string; label: string }[]>(`/api/records/organisation.${t}/options`)))
  return { branches: branches!, departments: departments! }
}, enabled: manage, retry: false })
interface Access { permission: string; title: string; scope: 'OWN' | 'TEAM' | 'BRANCH' | 'ALL' | null; from: string[] }
const checking = ref<Member | null>(null)
const access = useQuery({ queryKey: computed(() => ['access', checking.value?.id]), queryFn: () => get<Access[]>(`/api/members/${checking.value!.id}/access`), enabled: computed(() => !!checking.value) })
const reach = { ALL: 'Yes, everything', BRANCH: 'Their branch', TEAM: 'Their department', OWN: 'Their own records' }
function edit(member: Member) { problem.value = ''; editing.value = { ...member, roleIds: [...member.roleIds] } }
</script>

<template>
  <PageHeader title="Members"><UButton icon="i-lucide-user-plus" v-if="manage" @click="problem = ''; inviting = true">Invite someone</UButton></PageHeader>
  <p v-if="people.error.value" role="alert" class="text-bad">{{ people.error.value.message }}</p>
  <div class="panel overflow-x-auto">
    <table class="table stack">
      <thead class="max-sm:sr-only!"><tr><th scope="col">Name</th><th scope="col">Roles</th><th scope="col">Two-step login</th><th><span class="sr-only">Change</span></th></tr></thead>
      <tbody>
        <tr v-for="m in people.data.value?.members" :key="m.id">
          <th scope="row"><span class="flex items-center gap-3"><UAvatar :alt="m.name" size="sm" /><span>{{ m.name }}<span class="block font-normal text-quiet">{{ m.email }}</span></span><UBadge v-if="!m.active" color="warning" variant="subtle" class="rounded-full">Suspended</UBadge></span></th>
          <td data-label="Roles"><span class="flex flex-wrap gap-1"><UBadge v-for="r in m.roleIds" :key="r" color="neutral" variant="outline" class="rounded-full bg-panel">{{ roleName(r) }}</UBadge></span></td><td data-label="Two-step login"><UBadge :color="m.twoStepOn ? 'success' : 'neutral'" variant="subtle" class="rounded-full">{{ m.twoStepOn ? 'On' : 'Off' }}</UBadge></td>
          <td class="text-right whitespace-nowrap"><UButton color="neutral" variant="ghost"   :aria-label="`See access of ${m.name}`" @click="checking = m">Access</UButton><UButton color="neutral" variant="ghost" v-if="manage" :aria-label="`Change ${m.name}`" @click="edit(m)">Change</UButton></td>
        </tr>
      </tbody>
    </table>
  </div>
  <template v-if="people.data.value?.invitations.length">
    <h2 class="mt-8 mb-3 text-lg font-semibold">Waiting to join</h2>
    <ul class="panel divide-y divide-line text-sm">
      <li v-for="i in people.data.value.invitations" :key="i.id" class="flex flex-wrap items-center justify-between gap-2 px-4 py-2">
        <span>{{ i.email }}, {{ roleName(i.roleId) }}<span class="text-quiet">, until {{ formatMoment(i.expiresAt) }}</span></span><UButton color="neutral" variant="ghost" v-if="manage" @click="withdraw(i.id)">Withdraw</UButton>
      </li>
    </ul>
  </template>

  <ModalDialog v-if="checking" wide :title="`What ${checking.name} can do`" @close="checking = null">
    <table class="table"><thead><tr><th scope="col">Action</th><th scope="col">Allowed</th><th scope="col">Because of</th></tr></thead>
      <tbody><tr v-for="a in access.data.value" :key="a.permission"><td>{{ a.title }}</td><td>{{ a.scope ? reach[a.scope] : 'No' }}</td><td class="text-quiet">{{ a.from.join(', ') || 'No role gives this' }}</td></tr></tbody></table>
  </ModalDialog>
  <ModalDialog v-if="inviting" title="Invite someone" @close="inviting = false">
    <form class="space-y-4" novalidate @submit.prevent="sendInvite">
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <TextField v-model="invite.email" label="Email" type="email" :error="fields.email" />
      <FormField v-slot="f" label="Role" :error="fields.roleId"><select :id="f.id" v-model="invite.roleId" class="input"><option value="" disabled>Choose…</option><option v-for="r in roles.data.value?.roles" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
      <UButton type="submit"  :disabled="busy">Send invitation</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="editing" :title="editing.name" @close="editing = null">
    <form class="space-y-4 text-sm" @submit.prevent="save">
      <p v-if="problem" role="alert" class="text-bad">{{ fields.roleIds ?? problem }}</p>
      <fieldset><legend class="mb-1 font-medium">Roles</legend><label v-for="r in roles.data.value?.roles" :key="r.id" class="flex items-center gap-3 py-1"><input v-model="editing.roleIds" type="checkbox" class="size-4 accent-brand" :value="r.id" />{{ r.name }}</label></fieldset>
      <FormField v-if="places.data.value?.branches.length" v-slot="f" label="Branch"><select :id="f.id" v-model="editing.branchId" class="input"><option :value="null">None</option><option v-for="b in places.data.value.branches" :key="b.id" :value="b.id">{{ b.label }}</option></select></FormField>
      <FormField v-if="places.data.value?.departments.length" v-slot="f" label="Department"><select :id="f.id" v-model="editing.departmentId" class="input"><option :value="null">None</option><option v-for="d in places.data.value.departments" :key="d.id" :value="d.id">{{ d.label }}</option></select></FormField>
      <label v-if="editing.userId !== me?.userId" class="flex items-center gap-3"><input v-model="editing.active" type="checkbox" class="size-4 accent-brand" />Can sign in to this company</label>
      <div class="flex justify-between"><UButton type="submit"  :disabled="busy">Save</UButton><UButton color="error" variant="soft"   :disabled="busy" @click="drop">Remove from company</UButton></div>
    </form>
  </ModalDialog>
</template>
