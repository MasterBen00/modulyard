<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, Problem } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import CodeBox from './CodeBox.vue'
import { codeIn } from './kit'

const route = useRoute()
const router = useRouter()
const problem = ref('')
async function find(text: string) {
  problem.value = ''
  try {
    const { id } = await get<{ id: string }>(`/api/assets/find?code=${encodeURIComponent(codeIn(text))}`)
    // A label opens the asset, and the way back does not lead through here again.
    await (route.params.number ? router.replace(`/r/assets.asset/${id}`) : router.push(`/r/assets.asset/${id}`))
  } catch (error) {
    problem.value = (error instanceof Problem && error.fields.code) || (error as Error).message
  }
}
onMounted(() => { if (route.params.number) void find(String(route.params.number)) })
</script>

<template>
  <div class="mx-auto max-w-xl">
    <PageHeader title="Find an asset" note="Scan its label with the camera of your phone, or type the number." />
    <div class="panel p-4"><CodeBox button="Open" :error="problem" @code="find" /></div>
  </div>
</template>
