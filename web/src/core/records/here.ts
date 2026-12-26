import type { ComputedRef, InjectionKey } from 'vue'

/** The record whose page is open, for inputs that need to know. Its id is empty until the first save. */
export const hereKey: InjectionKey<ComputedRef<{ type: string; id: string | null | undefined }>> = Symbol('record')
