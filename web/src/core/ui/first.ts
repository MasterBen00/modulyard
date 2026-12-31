import { computed, onBeforeUnmount, onMounted, ref, toValue, watch, type MaybeRefOrGetter } from 'vue'

/**
 * The first part of a long list, and more of it when somebody asks. A page with thousands of rows takes long to draw, and nobody reads them all.
 * Goes with ShowMore.vue. On paper the whole list is there.
 */
export function useFirst<T>(list: MaybeRefOrGetter<readonly T[] | undefined>, step = 100, reset?: MaybeRefOrGetter<unknown>) {
  const most = ref(step)
  const all = computed(() => toValue(list) ?? [])
  const shown = computed(() => (all.value.length > most.value ? all.value.slice(0, most.value) : all.value))
  const left = computed(() => all.value.length - shown.value.length)
  const more = () => { most.value += step * 5 }
  if (reset !== undefined) watch(() => toValue(reset), () => { most.value = step })
  const everything = () => { most.value = Number.MAX_SAFE_INTEGER }
  onMounted(() => window.addEventListener('beforeprint', everything))
  onBeforeUnmount(() => window.removeEventListener('beforeprint', everything))
  return { shown, left, more }
}
