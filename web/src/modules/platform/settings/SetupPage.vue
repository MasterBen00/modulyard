<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { me } from '../../../core/session'
import PageHeader from '../../../core/ui/PageHeader.vue'
import CompanyForm from './CompanyForm.vue'

const router = useRouter()
const client = useQueryClient()
async function finish() {
  await client.invalidateQueries({ queryKey: ['types'] })
  await router.push('/')
}
</script>

<template>
  <PageHeader :title="`Set up ${me?.company?.name}`" note="Check these before you start. You can change them later under Settings." />
  <CompanyForm finish @saved="finish" />
</template>
