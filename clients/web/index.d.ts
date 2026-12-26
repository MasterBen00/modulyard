export class Problem extends Error {
  status: number
  /** Field name to what is wrong with it. */
  fields: Record<string, string>
}

export interface Row<Values> {
  id: string
  version: number
  archived: boolean
  values: Values
  /** The names of linked records. */
  labels: Record<string, string>
}

export interface Filter {
  field: string
  operator: 'is' | 'not' | 'contains' | 'more' | 'less' | 'at_least' | 'at_most' | 'empty' | 'filled' | 'one_of'
  value?: unknown
}

export interface Query {
  search?: string
  filters?: Filter[]
  /** A field name, with a minus in front for the largest first. */
  sort?: string
  archived?: boolean
  page?: number
  size?: number
}

export interface RecordsOf<Values> {
  find(query?: Query): Promise<{ rows: Row<Values>[]; total: number }>
  /** Every one, page by page. */
  all(query?: Omit<Query, 'page' | 'size'>): AsyncGenerator<Row<Values>>
  get(id: string): Promise<Row<Values>>
  /** @returns its id */
  add(values: { [Name in keyof Values]?: unknown }): Promise<string>
  /** Refused when somebody changed the record after the version you give. */
  change(id: string, version: number, values: { [Name in keyof Values]?: unknown }): Promise<void>
  act(id: string, action: string): Promise<void>
  archive(id: string): Promise<void>
  restore(id: string): Promise<void>
  files(id: string): Promise<{ id: string; name: string; size: number }[]>
  /** @returns the id of the file */
  attach(id: string, name: string, content: Blob | Uint8Array<ArrayBuffer> | string): Promise<string>
}

export interface Client<Names> {
  records<Type extends keyof Names & string>(type: Type): RecordsOf<Names[Type]>
  file(id: string): Promise<Uint8Array>
  call(method: string, path: string, body?: unknown): Promise<any>
}

/** @typeParam Names the record types: copy `web/src/core/records/names.ts` of your app, and give its `RecordNames` */
export function connect<Names = Record<string, Record<string, any>>>(options: { url: string; key: string; fetch?: typeof fetch; patience?: number }): Client<Names>

export function verify(message: { secret: string; body: string; headers: Headers | Record<string, string | string[] | undefined>; now?: number }): Promise<boolean>
