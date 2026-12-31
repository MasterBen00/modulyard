export interface ImportStatus {
  recordType: string
  status: 'uploaded' | 'checking' | 'checked' | 'check_failed' | 'running' | 'done' | 'undone'
  rowCount: number
  nextRow: number
  added: number
  right: number
  problems: { row: number; message: string }[]
}

export function importWorking(status: ImportStatus['status']) {
  return status === 'checking' || status === 'running'
}
