<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { api } from './documents'
import SignFieldsDialog from './SignFieldsDialog.vue'

interface View { version: number | null; fileName: string | null; fingerprint: string | null; people: { name: string; email: string; state: string; askedAt: string | null; openedAt: string | null; doneAt: string | null; signedAs: string | null; reason: string | null; address: string | null; code: boolean; fields: number }[]; sealed: boolean }
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'signers', props.record.version]), queryFn: () => get<View>(`${api}/signings/${props.record.id}`) })
const drafted = computed(() => (props.record.values.signers ?? []) as { name: string; email: string }[])
const placing = ref(false)
const words: Record<string, string> = { WAITING: 'Asked later', ASKED: 'Waiting', SIGNED: 'Signed', DECLINED: 'Declined' }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Signatures">
    <h2 class="font-semibold">Signatures</h2>
    <template v-if="!data?.people.length">
      <p class="mt-2 text-quiet">Everybody gets an email with an address of their own when you send this.</p>
      <UButton v-if="type.canEdit && record.values.state === 'DRAFT' && drafted.length" class="mt-3" color="neutral" variant="outline" icon="i-lucide-pen-line" @click="placing = true">Put fields on the pages</UButton>
    </template>
    <template v-else>
      <ol class="mt-2 divide-y divide-line">
        <li v-for="p in data.people" :key="p.email" class="py-2">
          <p class="flex items-center justify-between gap-2"><span class="min-w-0 truncate font-medium">{{ p.name }}</span><UBadge :color="p.state === 'SIGNED' ? 'success' : p.state === 'DECLINED' ? 'error' : 'neutral'" variant="subtle" class="shrink-0 rounded-full">{{ words[p.state] }}</UBadge></p>
          <p class="break-words text-quiet">{{ p.email }}<template v-if="p.code">, with a code</template><template v-if="p.fields">, {{ p.fields }} {{ p.fields === 1 ? 'field' : 'fields' }}</template></p>
          <p v-if="p.signedAs" class="break-words text-quiet">As {{ p.signedAs }}, {{ formatMoment(p.doneAt!) }}, from {{ p.address }}</p>
          <p v-else-if="p.reason" class="break-words">{{ p.reason }} <span class="text-quiet">{{ formatMoment(p.doneAt!) }}</span></p>
          <p v-else-if="p.askedAt" class="text-quiet">{{ p.openedAt ? `Opened ${formatMoment(p.openedAt)}` : `Asked ${formatMoment(p.askedAt)}, not opened yet` }}</p>
        </li>
      </ol>
      <p class="mt-2 border-t border-line pt-3 text-quiet">They sign version {{ data.version }}, {{ data.fileName }}. SHA-256: <span class="text-xs break-all">{{ data.fingerprint }}</span></p>
      <UButton v-if="record.values.state === 'SIGNED' && data.sealed" class="mt-3" external :to="`${api}/signings/${record.id}/sealed`" icon="i-lucide-file-check-2">Signed copy with history</UButton>
      <p v-else-if="record.values.state === 'SIGNED'" class="mt-3 text-quiet">The signed copy is being made. Open this page again in a minute.</p>
    </template>
    <SignFieldsDialog v-if="placing" :id="record.id" :people="drafted" @close="placing = false" />
  </section>
</template>
