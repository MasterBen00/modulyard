<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

interface Page { company: string; note: string | null; levels: { id: string; name: string }[]; years: { id: string; name: string }[] }
const route = useRoute()
const path = `/api/open/school/${route.params.company as string}/apply`
const { data: p, error } = useQuery({ queryKey: ['open-apply', path], queryFn: () => get<Page>(path), retry: false, refetchOnWindowFocus: false })
const fresh = () => ({ child: '', born: '', sex: '', level: '', year: '', beforeSchool: '', health: '', wishes: '' })
const f = reactive({ ...fresh(), name: '', relation: 'MOTHER', email: '', phone: '', address: '', agreed: false, website: '' })
const number = ref('')
const form = useForm()
async function send() { await form.submit(async () => { number.value = (await post<{ number: string }>(path, { ...f, born: f.born || null, level: f.level || null, year: f.year || null })).number; window.scrollTo(0, 0) }) }
function another() { Object.assign(f, fresh(), { agreed: false }); number.value = '' }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-8 sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">You cannot apply here now</h1><p class="mt-2 text-sm text-quiet">Please call the school.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <section v-else-if="number" class="panel p-6" role="status"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h1 class="mt-2 text-xl font-semibold">Thank you, we got your application</h1><p class="mt-2 text-sm">Its number is <strong>{{ number }}</strong>. We sent you an email and write again as soon as we have read it.</p><UButton class="mt-4" color="neutral" variant="outline" @click="another">Apply for another child</UButton></section>
    <template v-else>
      <header><p class="text-sm text-quiet">{{ p.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Apply for a place</h1><p v-if="p.note" class="mt-2 whitespace-pre-line">{{ p.note }}</p></header>
      <form class="panel space-y-6 p-5 text-sm sm:p-6" novalidate @submit.prevent="send">
        <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Your child</legend>
          <TextField v-model="f.child" label="Full name" required maxlength="200" :error="form.fields.value.child" />
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.born" label="Date of birth" type="date" required :error="form.fields.value.born" /><FormField v-slot="x" label="Girl or boy"><select :id="x.id" v-model="f.sex" class="input"><option value="">Prefer not to say</option><option value="GIRL">Girl</option><option value="BOY">Boy</option><option value="OTHER">Other</option></select></FormField>
            <FormField v-slot="x" label="For level" required :error="form.fields.value.level"><select :id="x.id" v-model="f.level" class="input"><option value="">Choose one</option><option v-for="l in p.levels" :key="l.id" :value="l.id">{{ l.name }}</option></select></FormField><FormField v-if="p.years.length" v-slot="x" label="For year"><select :id="x.id" v-model="f.year" class="input"><option value="">As soon as possible</option><option v-for="y in p.years" :key="y.id" :value="y.id">{{ y.name }}</option></select></FormField></div>
          <TextField v-model="f.beforeSchool" label="School now" maxlength="200" /><FormField v-slot="x" label="Allergies, medicine or illness we should know"><textarea :id="x.id" v-model="f.health" class="input min-h-16" maxlength="2000" /></FormField>
        </fieldset>
        <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">You</legend><h2 class="text-base font-semibold">You</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><FormField v-slot="x" label="You are the"><select :id="x.id" v-model="f.relation" class="input"><option value="MOTHER">Mother</option><option value="FATHER">Father</option><option value="GRANDPARENT">Grandparent</option><option value="GUARDIAN">Guardian</option><option value="OTHER">Somebody else</option></select></FormField>
            <TextField v-model="f.email" label="Your email" type="email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><TextField v-model="f.phone" label="Your phone" type="tel" maxlength="40" autocomplete="tel" /></div>
          <TextField v-model="f.address" label="Address" maxlength="500" autocomplete="street-address" /><FormField v-slot="x" label="Anything you want to ask or tell us"><textarea :id="x.id" v-model="f.wishes" class="input min-h-20" maxlength="2000" /></FormField>
        </fieldset>
        <div class="hidden" aria-hidden="true"><label>Website<input v-model="f.website" tabindex="-1" autocomplete="off"></label></div>
        <label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>The school may keep these details to decide about the application</span></label><p v-if="form.fields.value.agreed" class="text-bad">{{ form.fields.value.agreed }}</p>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" size="lg" :loading="form.busy.value">Send the application</UButton>
      </form>
    </template>
  </main>
</template>
