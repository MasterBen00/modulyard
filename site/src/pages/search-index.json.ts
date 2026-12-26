import type { APIRoute } from 'astro';
import { docParts } from '../data/docs';
import { siteSearch } from '../data/site-search';

export const GET: APIRoute = () => new Response(JSON.stringify([
  ...docParts.map(({ title, heading, href, text }) => ['Docs', title, heading, href, text]),
  ...siteSearch.filter(({ kind }) => kind !== 'Documentation').map(({ kind, title, summary, href, keywords }) => [kind, title, '', href, `${summary} ${keywords}`]),
]), { headers: { 'Content-Type': 'application/json; charset=utf-8' } });
