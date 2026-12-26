export const allowIndexing = import.meta.env.PUBLIC_SITE_INDEXABLE === 'true';

/** Where the code is, once it is public. */
export function sourceUrl() {
  const configured = import.meta.env.PUBLIC_SOURCE_URL?.trim();
  if (!configured) return undefined;
  const url = new URL(configured);
  if (url.protocol !== 'https:' || url.username || url.password) throw new Error('PUBLIC_SOURCE_URL must be an HTTPS address.');
  return url.href;
}

export function publicAccess() {
  const configured = import.meta.env.PUBLIC_ACCESS_URL?.trim();
  if (!configured) return undefined;

  const url = new URL(configured);
  if (!(url.protocol === 'https:' && !url.username && !url.password) && !(url.protocol === 'mailto:' && url.pathname.includes('@'))) {
    throw new Error('PUBLIC_ACCESS_URL must be an HTTPS address or a public mailto link.');
  }
  return { href: url.href, label: import.meta.env.PUBLIC_ACCESS_LABEL?.trim() || 'Request early access' };
}
