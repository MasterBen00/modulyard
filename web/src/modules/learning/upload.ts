import { post, unreachable } from '../../core/api'

const wait = (ms: number) => new Promise((done) => setTimeout(done, ms))

/** Sends a file in parts. When the connection is lost, only the part that was on its way is sent again. */
export async function sendFile(startAt: string, partsAt: string, file: File, progress: (percent: number) => void): Promise<string> {
  const { id, partSize, parts } = await post<{ id: string; partSize: number; parts: number }>(startAt, { name: file.name, size: file.size })
  for (let i = 0; i < parts; i++) {
    const body = new FormData()
    body.append('file', file.slice(i * partSize, (i + 1) * partSize), 'part')
    for (let tries = 1; ; tries++) {
      try {
        await post(`${partsAt}/${id}/${i}`, body)
        break
      } catch (error) {
        if (!unreachable(error) || tries === 6) throw error
        await wait(tries * 1500)
      }
    }
    progress(Math.round((100 * (i + 1)) / parts))
  }
  return id
}
