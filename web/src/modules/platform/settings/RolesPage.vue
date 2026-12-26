<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post, put, remove } from '../../../core/api'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { toast } from '../../../core/ui/toast'
import { rolesQuery, type Reach, type Role } from './access'

const client = useQueryClient()
const { data, error } = useQuery(rolesQuery)
const { busy, problem, fields, submit } = useForm()
const editing = ref<{ id: string | null; name: string; permissions: Record<string, Reach> } | null>(null)
const reaches: [Reach, string][] = [['ALL', 'All records'], ['BRANCH', 'Their branch'], ['TEAM', 'Their department'], ['OWN', 'Their own records']]
function edit(role?: Role) { problem.value = ''; editing.value = { id: role?.id ?? null, name: role?.name ?? '', permissions: { ...role?.permissions } } }
function set(key: string, value: string) {
  if (value) editing.value!.permissions[key] = value as Reach
  else delete editing.value!.permissions[key]
}
async function finish(work: () => Promise<unknown>, done: string) {
  if (!(await submit(work))) return
  editing.value = null
  toast(done)
  await client.invalidateQueries({ queryKey: ['roles'] })
}
function save() {
  const { id, name, permissions } = editing.value!
  return finish(() => (id ? put(`/api/roles/${id}`, { name, permissions }) : post('/api/roles', { name, permissions })), 'Saved')
}
</script>

<template>
  <PageHeader title="Roles"><UButton icon="i-lucide-plus"   @click="edit()">Add role</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <ul class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="r in data?.roles" :key="r.id" class="flex items-center justify-between gap-3 px-4 py-2.5">
      <span><span class="font-medium">{{ r.name }}</span><span class="block text-quiet">{{ r.owner ? 'Full access to everything' : `${Object.keys(r.permissions).length} permissions` }}, {{ r.members }} {{ r.members === 1 ? 'member' : 'members' }}</span></span>
      <UButton color="neutral" variant="ghost" v-if="!r.owner" :aria-label="`Change ${r.name}`" @click="edit(r)">Change</UButton>
    </li>
  </ul>
  <ModalDialog v-if="editing" wide :title="editing.id ? 'Change role' : 'Add role'" @close="editing = null">
    <form class="space-y-5" novalidate @submit.prevent="save">
      <p v-if="problem && !fields.name" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <TextField v-model="editing.name" label="Name" maxlength="80" :error="fields.name" />
      <fieldset v-for="m in data?.modules" :key="m.key">
        <legend class="mb-1 font-semibold">{{ m.title }}</legend>
        <label v-for="p in m.permissions" :key="p.key" class="flex items-center justify-between gap-4 border-t border-line py-1.5 text-sm">{{ p.title }}
          <select class="input max-w-44" :value="editing.permissions[p.key] ?? ''" @change="set(p.key, ($event.target as HTMLSelectElement).value)">
            <option value="">No</option><template v-if="p.scoped"><option v-for="[v, t] in reaches" :key="v" :value="v">{{ t }}</option></template><option v-else value="ALL">Yes</option>
          </select>
        </label>
      </fieldset>
      <div class="flex justify-between"><UButton type="submit"  :disabled="busy">Save</UButton><UButton color="error" variant="soft" v-if="editing.id" :disabled="busy" @click="finish(() => remove(`/api/roles/${editing!.id}`), 'Role removed')">Remove role</UButton></div>
    </form>
  </ModalDialog>
</template>
