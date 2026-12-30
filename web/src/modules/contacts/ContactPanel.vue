<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import ConnectionsPanel from './ConnectionsPanel.vue'
import DuplicatesPanel from './DuplicatesPanel.vue'
import PlacesPanel from './PlacesPanel.vue'
import PersonalDataPanel from './PersonalDataPanel.vue'
import PortalPanel from './PortalPanel.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <DuplicatesPanel :type="type" :record="record" />
  <ConnectionsPanel :type="type" :record="record" />
  <PlacesPanel :type="type" :record="record" />
  <PortalPanel :type="type" :record="record" />
  <PersonalDataPanel :type="type" :record="record" />
</template>
