import { post } from '../../core/api'

export function photo(path: string, file: File) {
  const body = new FormData()
  body.append('file', file)
  return post(path, body)
}
