import type { APIRoute } from 'astro';
import { kits, modules } from '../data/catalog';
import { docs } from '../data/docs';
import { allowIndexing } from '../data/release';
import { kitSetupPaths, kitSetupHref } from '../data/kit-setup-paths';

const pages = Object.keys(import.meta.glob('./**/index.astro')).map((path) => '/' + path.slice(2, -'index.astro'.length));
const paths = [
  ...pages,
  ...docs.map(({ href }) => href),
  ...kits.map(({ id }) => `/kits/${id}/`),
  ...modules.map(({ id }) => `/modules/${id}/`),
  ...Object.keys(kitSetupPaths).map(kitSetupHref),
].sort();

export const GET: APIRoute = ({ site }) => {
  const entries = site && allowIndexing
    ? paths.map((path) => `  <url><loc>${new URL(path, site).href}</loc></url>`)
    : [];
  const xml = ['<?xml version="1.0" encoding="UTF-8"?>', '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">', ...entries, '</urlset>'].join('\n') + '\n';
  return new Response(xml, { headers: { 'Content-Type': 'application/xml; charset=utf-8' } });
};
