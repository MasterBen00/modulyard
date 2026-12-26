import type { WebModule } from '../../core/modules'

export default {
  key: 'organisation',
  title: 'Organisation',
  icon: 'i-lucide-building-2',
  order: 900,
  group: 'Manage',
  icons: { 'organisation.branch': 'i-lucide-map-pin', 'organisation.department': 'i-lucide-network', 'organisation.approval_rule': 'i-lucide-stamp', 'organisation.keep_rule': 'i-lucide-trash' },
} satisfies WebModule
