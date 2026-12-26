import { post } from '../../core/api'

export const pictureUrl = (id: string) => `/api/website/pictures/${id}`
const WIDEST = 1920

/** Photos from a phone are far too large for a page. They are made smaller here, before they are sent. */
async function smaller(file: File): Promise<Blob> {
  if (file.type === 'image/gif' || file.size < 300_000) return file
  let picture: ImageBitmap
  try {
    picture = await createImageBitmap(file)
  } catch {
    return file
  }
  const scale = Math.min(1, WIDEST / Math.max(picture.width, picture.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(picture.width * scale)
  canvas.height = Math.round(picture.height * scale)
  canvas.getContext('2d')!.drawImage(picture, 0, 0, canvas.width, canvas.height)
  picture.close()
  const made = await new Promise<Blob | null>((done) => canvas.toBlob(done, 'image/webp', 0.85))
  return made && made.size < file.size ? made : file
}

export async function upload(file: File): Promise<string> {
  const form = new FormData()
  form.append('file', await smaller(file), file.name)
  return (await post<{ id: string }>('/api/website/pictures', form)).id
}
