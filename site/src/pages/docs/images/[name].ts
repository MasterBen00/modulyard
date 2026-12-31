import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { APIRoute } from 'astro';
import { docsFolder } from '../../../data/docs';

const folders = ['using', 'kits'].map((group) => join(docsFolder, group, 'images'));
export const getStaticPaths = () => folders.flatMap((folder) => existsSync(folder)
  ? readdirSync(folder).filter((name) => name.endsWith('.webp')).map((name) => ({ params: { name }, props: { folder } }))
  : []);
export const GET: APIRoute = ({ params, props }) => new Response(new Uint8Array(readFileSync(join(props.folder, params.name!))), { headers: { 'Content-Type': 'image/webp' } });
