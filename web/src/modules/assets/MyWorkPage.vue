<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate } from '../../core/format'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import { attempt } from '../../core/ui/toast'
import { myWork, type Job, type Order } from './myWork'
import OrderWork from './OrderWork.vue'

/** The work orders of the person who holds this phone. It opens and works without a connection. */
const work = myWork()
const picked = ref('')
const current = computed(() => work.shown.value?.orders.find((o: Order) => o.id === picked.value))
function pick(id: string) { picked.value = id; scrollTo(0, 0) }
const save = (id: string, title: string, job: Job) => attempt(() => work.add(title, id, job))
</script>

<template>
  <OfflinePage :title="current ? current.title : 'My work orders'" :note="current?.number" :work :back="!!current" @back="pick('')">
    <template #default="{ known }">
      <OrderWork v-if="current" :key="current.id" :order="current" :items="known.items" :today="known.today" @save="(title, job) => save(current!.id, title, job)" @done="pick('')" />
      <template v-else>
        <div v-if="!known.orders.length" class="panel p-8 text-center"><UIcon name="i-lucide-wrench" class="size-8 text-quiet" /><h2 class="mt-2 font-semibold">No work for you</h2><p class="mt-1 text-sm text-quiet">New work orders show up here.</p></div>
        <ul v-else class="space-y-3"><li v-for="o in known.orders" :key="o.id"><button type="button" class="panel w-full p-4 text-left" @click="pick(o.id)"><span class="flex items-start justify-between gap-3"><span class="min-w-0 font-medium break-words">{{ o.title }}</span><UBadge v-if="o.state === 'STARTED'" variant="subtle" class="shrink-0 rounded-full">Started</UBadge><UBadge v-else-if="o.priority === 'URGENT' || o.priority === 'HIGH'" color="warning" variant="subtle" class="shrink-0 rounded-full">{{ o.priority === 'URGENT' ? 'Urgent' : 'High' }}</UBadge></span><span class="block text-sm text-quiet">{{ o.asset }}{{ o.place ? `, ${o.place}` : '' }}</span><span v-if="o.dueOn" class="block text-sm" :class="o.dueOn < known.today ? 'text-bad' : 'text-quiet'">Due on {{ formatDate(o.dueOn) }}</span></button></li></ul>
      </template>
    </template>
  </OfflinePage>
</template>
