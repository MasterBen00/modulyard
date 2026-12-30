<script setup lang="ts">
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { useFirstSteps } from './steps'

const { mine, groups, all, done, error, hidden, hide } = useFirstSteps()
</script>

<template>
  <PageHeader title="First steps" :note="all.length ? `${done} of ${all.length} done. Do only what your company needs, in any order.` : 'A short way into every part of the app.'">
    <UButton v-if="all.length" color="neutral" variant="outline" to="/move-in">Bring your data</UButton><UButton v-if="all.length" color="neutral" variant="outline" @click="attempt(() => hide(!hidden), hidden ? 'Shown on the home page' : 'Hidden on the home page')">{{ hidden ? 'Show on the home page' : 'Hide on the home page' }}</UButton>
  </PageHeader>
  <p v-if="!mine" class="panel p-5 text-sm text-quiet">Only an owner of the company sees the first steps.</p>
  <p v-else-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!all.length" class="h-64 rounded-xl" aria-label="Loading" />
  <div v-else class="grid items-start gap-5 lg:grid-cols-2">
    <section v-for="g in groups" :key="g.key" class="panel p-2" :aria-label="g.title">
      <h2 class="flex items-center gap-2 px-3 pt-2 pb-1 font-semibold"><UIcon :name="g.icon" class="size-4 text-brand" /><span class="flex-1">{{ g.title }}</span><span class="text-sm font-normal text-quiet">{{ g.steps.filter((s) => s.done).length }} of {{ g.steps.length }}</span></h2>
      <RouterLink v-for="s in g.steps" :key="s.key" :to="s.to" class="flex items-start gap-3 rounded-lg px-3 py-2.5 text-sm hover:bg-raised">
        <UIcon :name="s.done ? 'i-lucide-circle-check' : 'i-lucide-circle'" class="mt-0.5 size-4 shrink-0" :class="s.done ? 'text-brand' : 'text-quiet'" />
        <span class="min-w-0"><strong class="block font-medium" :class="s.done && 'text-quiet'">{{ s.title }}<span class="sr-only">{{ s.done ? ', done' : ', not done yet' }}</span></strong><span class="text-quiet">{{ s.text }}</span></span>
      </RouterLink>
    </section>
  </div>
</template>
