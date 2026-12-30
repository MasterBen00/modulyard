<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { attempt } from '../../core/ui/toast'

/** The address behind which somebody outside reads and answers, without signing in. */
const props = defineProps<{ kind: string; id: string; canEdit: boolean }>()
const client = useQueryClient()
const path = `/api/construction/pages/${props.kind}/${props.id}`
const { data: p } = useQuery({ queryKey: ['side', 'construction', 'page', props.id], queryFn: () => get<{ address: string; seenAt: string | null }>(path) })
const copy = () => attempt(() => navigator.clipboard.writeText(p.value!.address), 'Copied')
const renew = () => attempt(async () => { await post(path); await client.invalidateQueries({ queryKey: ['side'] }) }, 'The old address does not work any more')
</script>

<template>
  <div v-if="p" class="border-t border-line pt-3"><p class="text-quiet">{{ p.seenAt ? `Opened ${formatMoment(p.seenAt)}` : 'Not opened yet' }}</p><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="p.address" target="_blank" rel="noopener" class="link">See their page</a><button type="button" class="link" @click="copy">Copy its address</button><button v-if="canEdit" type="button" class="link" @click="renew">Make a new address</button></p></div>
</template>
