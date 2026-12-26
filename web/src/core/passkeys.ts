/** What the browser and the server say to each other about passkeys. The browser wants bytes, the server text. */
const bytes = (text: string) => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0))
const text = (buffer: ArrayBuffer | null) => (buffer ? btoa(String.fromCharCode(...new Uint8Array(buffer))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') : undefined)

export const passkeysWork = () => typeof window.PublicKeyCredential === 'function'

interface Known { type: 'public-key'; id: string }
type Creating = Omit<PublicKeyCredentialCreationOptions, 'challenge' | 'user' | 'excludeCredentials'> & { challenge: string; user: { id: string; name: string; displayName: string }; excludeCredentials: Known[] }

/** Somebody who closes the window of the device wants nothing, so that is no problem to show. */
async function asked(work: () => Promise<Credential | null>) {
  try {
    return (await work()) as PublicKeyCredential | null
  } catch (e) {
    const name = e instanceof DOMException ? e.name : ''
    if (name === 'NotAllowedError' || name === 'AbortError') return null
    if (name === 'InvalidStateError') throw new Error('This device already has a passkey for your account.')
    if (name === 'SecurityError') throw new Error('Passkeys work only at the usual address of this app.')
    throw e
  }
}
const same = (c: PublicKeyCredential) => ({ id: c.id, rawId: text(c.rawId), type: c.type, clientExtensionResults: {} })

export async function makePasskey(o: Creating) {
  const made = await asked(() => navigator.credentials.create({ publicKey: { ...o, challenge: bytes(o.challenge), user: { ...o.user, id: bytes(o.user.id) }, excludeCredentials: o.excludeCredentials.map((k) => ({ ...k, id: bytes(k.id) })) } }))
  if (!made) return null
  const r = made.response as AuthenticatorAttestationResponse
  return { ...same(made), response: { clientDataJSON: text(r.clientDataJSON), attestationObject: text(r.attestationObject), transports: r.getTransports?.() ?? [] } }
}

export async function usePasskey(o: Omit<PublicKeyCredentialRequestOptions, 'challenge'> & { challenge: string }) {
  const used = await asked(() => navigator.credentials.get({ publicKey: { ...o, challenge: bytes(o.challenge) } }))
  if (!used) return null
  const r = used.response as AuthenticatorAssertionResponse
  return { ...same(used), response: { clientDataJSON: text(r.clientDataJSON), authenticatorData: text(r.authenticatorData), signature: text(r.signature), userHandle: text(r.userHandle) } }
}
