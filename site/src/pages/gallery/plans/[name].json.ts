import type { APIRoute, GetStaticPaths } from 'astro';
import { gallery } from '../../../data/gallery';

export const getStaticPaths: GetStaticPaths = () => gallery.plans.map((plan) => ({ params: { name: plan.name }, props: { plan } }));

// What `node cli/modulyard.mjs describe --plan parking` reads.
export const GET: APIRoute = ({ props }) => new Response(JSON.stringify(props.plan, null, 2), { headers: { 'Content-Type': 'application/json; charset=utf-8' } });
