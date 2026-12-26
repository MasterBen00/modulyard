import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { APIRoute } from 'astro';
import { docsFolder } from '../../../data/docs';

const folder = join(docsFolder, 'using', 'images');
export const getStaticPaths = () => readdirSync(folder).map((name) => ({ params: { name } }));
export const GET: APIRoute = ({ params }) => new Response(new Uint8Array(readFileSync(join(folder, params.name!))), { headers: { 'Content-Type': 'image/webp' } });
