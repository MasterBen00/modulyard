import type { APIRoute } from 'astro';
import { gallery } from '../../data/gallery';

// What `node cli/modulyard.mjs directory` and `install-module` read.
export const GET: APIRoute = () => new Response(JSON.stringify({
  modules: gallery.modules,
  plans: gallery.plans.map(({ name, title, about, by, group, needs }) => ({ name, title, about, by, group, needs })),
}), { headers: { 'Content-Type': 'application/json; charset=utf-8' } });
