import { get } from '../../../core/api'

export type Reach = 'OWN' | 'TEAM' | 'BRANCH' | 'ALL'
export interface Role { id: string; name: string; owner: boolean; permissions: Record<string, Reach>; members: number }
export interface Module { key: string; title: string; permissions: { key: string; title: string; scoped: boolean }[] }
export const rolesQuery = { queryKey: ['roles'], queryFn: () => get<{ roles: Role[]; modules: Module[] }>('/api/roles') }
