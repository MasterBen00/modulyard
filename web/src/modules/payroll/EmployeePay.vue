<script setup lang="ts">
import { computed } from 'vue'
import { listWith } from '../../core/records/address'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
const withThem = (type: string) => newWith(type, { employeeId: props.record.id }, { employeeId: props.record.values.name as string })
const links = computed(() => [
  can('payroll.payslip.view') && { title: 'Payslips', icon: 'i-lucide-receipt-text', to: listWith('payroll.payslip', [{ field: 'employeeId', operator: 'is', value: props.record.id }]) },
  can('payroll.input.create') && { title: 'Add a bonus or deduction', icon: 'i-lucide-list-plus', to: withThem('payroll.input') },
  can('payroll.loan.create') && { title: 'Add a loan or advance', icon: 'i-lucide-piggy-bank', to: withThem('payroll.loan') },
  !!props.record.values.leftOn && can('payroll.input.create') && can('hr.salary.view') && { title: 'Final settlement', icon: 'i-lucide-door-open', to: `/payroll/leaving/${props.record.id}` },
  can('payroll.tax_profile.create') && { title: 'Add a tax profile', icon: 'i-lucide-user-round-cog', to: withThem('payroll.tax_profile') },
].filter((l) => !!l))
</script>

<template>
  <section v-if="links.length" class="panel p-3 text-sm" aria-label="Pay">
    <h2 class="px-2.5 pt-1.5 pb-1 font-semibold">Pay</h2>
    <UButton v-for="l in links" :key="l.title" color="neutral" variant="ghost" class="w-full" :icon="l.icon" :to="l.to">{{ l.title }}</UButton>
  </section>
</template>
