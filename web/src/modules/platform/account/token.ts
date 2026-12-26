/** Reads the private part of an emailed link, then removes it from the address bar and history. */
export function takeToken(): string {
  const token = location.hash.slice(1)
  if (token) history.replaceState(history.state, '', location.pathname)
  return token
}
