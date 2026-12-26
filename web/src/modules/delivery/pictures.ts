/** Whether this is the code of the customer, or null when this browser cannot say. The server always checks it too. */
export async function codeFits(job: string, code: string, check: string): Promise<boolean | null> {
  if (!crypto.subtle) return null
  const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(`${job}:${code}`))
  return [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, '0')).join('') === check
}
