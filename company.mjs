// One company out of the many in the app: saved in a folder of its own, and put back without touching the others.
import { spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'

/** People stay signed in or out as they are, so this is neither saved nor put back. */
const LEFT_ALONE = ['platform.session']
const BUCKET = 'modulyard'
const ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/

const quote = (text) => `'${String(text).replaceAll("'", "''")}'`

export function companyTools({ root, app, compose, inFiles }) {
  function sql(text) {
    const made = spawnSync('docker', ['compose', 'exec', '-T', 'db', 'psql', '-q', '-At', '-U', 'postgres', '-d', 'modulyard', '-v', 'ON_ERROR_STOP=1', '-f', '-'], { cwd: root, input: text, encoding: 'utf8', maxBuffer: 1 << 28 })
    if (made.status !== 0) throw new Error(`The database said: ${(made.stderr || made.error?.message || '').trim().split('\n').slice(0, 4).join('\n')}`)
    return made.stdout.trim()
  }

  function find(name) {
    const all = JSON.parse(sql("SELECT coalesce(json_agg(json_build_object('id', id, 'name', name) ORDER BY name, id), '[]') FROM platform.company;"))
    const fits = all.filter((c) => c.id === name || c.name.toLowerCase() === (name ?? '').toLowerCase())
    if (fits.length === 1) return fits[0]
    const listed = (fits.length ? fits : all).slice(0, 30).map((c) => `  ${c.id}  ${c.name}`).join('\n')
    throw new Error(`${fits.length ? 'Several companies have this name. Use the id' : 'Say which company, by name or id'}:\n${listed}`)
  }

  /** Every table with rows of a company, and the version of each module's tables. */
  const shape = () => JSON.parse(sql(`
    CREATE FUNCTION pg_temp.versions() RETURNS json LANGUAGE plpgsql AS $$
    DECLARE s text; v text; made jsonb := '{}';
    BEGIN
      FOR s IN SELECT n.nspname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relname = 'flyway_schema_history' AND c.relkind = 'r' ORDER BY 1 LOOP
        EXECUTE format('SELECT version FROM %I.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1', s) INTO v;
        made := made || jsonb_build_object(s, v);
      END LOOP;
      RETURN made;
    END $$;
    SELECT json_build_object('versions', pg_temp.versions(), 'tables', (
      SELECT json_agg(json_build_object('name', format('%I.%I', n.nspname, c.relname),
               'columns', (SELECT json_agg(quote_ident(a.attname) ORDER BY a.attnum) FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped AND a.attgenerated = ''),
               'people', (SELECT coalesce(json_agg(quote_ident(a.attname)), '[]') FROM pg_constraint k JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY (k.conkey)
                           WHERE k.contype = 'f' AND k.conrelid = c.oid AND k.confrelid = 'platform.app_user'::regclass AND a.attname <> 'company_id')) ORDER BY n.nspname, c.relname)
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
       WHERE c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema') AND n.nspname NOT LIKE 'pg_t%'
         AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'company_id' AND NOT a.attisdropped)),
      'company', (SELECT json_agg(quote_ident(attname) ORDER BY attnum) FROM pg_attribute WHERE attrelid = 'platform.company'::regclass AND attnum > 0 AND NOT attisdropped AND attgenerated = ''),
      'user', (SELECT json_agg(quote_ident(attname) ORDER BY attnum) FROM pg_attribute WHERE attrelid = 'platform.app_user'::regclass AND attnum > 0 AND NOT attisdropped AND attgenerated = ''));`))

  const inDb = (...command) => compose('exec', '-T', '-u', 'postgres', 'db', ...command)
  const clean = () => compose('exec', '-T', 'db', 'rm', '-rf', '/tmp/company', '/tmp/company.tar.gz')

  async function save(name, to) {
    const company = find(name)
    const folder = resolve(to ?? join(root, 'backups', `${company.name.toLowerCase().replaceAll(/[^a-z0-9]+/g, '-').replaceAll(/^-|-$/g, '') || 'company'}-${new Date().toISOString().slice(0, 19).replaceAll(':', '-')}`))
    if (existsSync(join(folder, 'company.json'))) throw new Error(`${folder} already holds a company. Choose another folder.`)
    mkdirSync(folder, { recursive: true })
    const now = shape()
    const tables = now.tables.filter((t) => !LEFT_ALONE.includes(t.name))
    const id = quote(company.id)
    const people = tables.flatMap((t) => t.people.map((c) => `SELECT ${c} FROM ${t.name} WHERE company_id = ${id}`))
    await clean()
    await inDb('mkdir', '/tmp/company')
    try {
      // The database first: a file added in between is then only an extra, never a missing one.
      sql(['BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;',
        `COPY (SELECT ${now.company} FROM platform.company WHERE id = ${id}) TO '/tmp/company/company.copy';`,
        `COPY (SELECT ${now.user} FROM platform.app_user WHERE id IN (${people.join(' UNION ')})) TO '/tmp/company/people.copy';`,
        ...tables.map((t) => `COPY (SELECT ${t.columns} FROM ${t.name} WHERE company_id = ${id}) TO '/tmp/company/${t.name.replaceAll('"', '')}.copy';`), 'COMMIT;'].join('\n'))
      await inDb('tar', '-C', '/tmp/company', '-czf', '/tmp/company.tar.gz', '.')
      await compose('cp', 'db:/tmp/company.tar.gz', join(folder, 'data.tar.gz'))
    } finally {
      await clean()
    }
    await inFiles(folder, 'bash', '-c', `mkdir -p /files/${BUCKET}/${company.id} && tar -C /files/${BUCKET}/${company.id} -czf /backup/files.tar.gz .`)
    writeFileSync(join(folder, 'company.json'), `${JSON.stringify({ app: app.slug, company, made: new Date().toISOString(), versions: now.versions, columns: { company: now.company, user: now.user }, tables: tables.map(({ name, columns }) => ({ name, columns })) }, null, 1)}\n`)
    return { folder, company }
  }

  async function restore(from, yes) {
    const folder = resolve(from ?? '')
    if (!from || !['company.json', 'data.tar.gz', 'files.tar.gz'].every((f) => existsSync(join(folder, f)))) throw new Error('Say which company: node dev.mjs restore-company backups/<folder> --yes')
    const about = JSON.parse(readFileSync(join(folder, 'company.json'), 'utf8'))
    if (about.app !== app.slug) throw new Error(`This was saved from another app, ${about.app}.`)
    if (!ID.test(about.company.id)) throw new Error('This file does not hold a company.')
    const now = shape()
    const other = Object.keys({ ...now.versions, ...about.versions }).filter((m) => now.versions[m] !== about.versions[m])
    if (other.length) throw new Error(`The tables have changed since this was saved (${other.join(', ')}). Use the version of the app from ${about.made.slice(0, 10)}, put the company back there, and save it again after the update.`)
    if (!yes) throw new Error(`This replaces everything of ${about.company.name} with how it was on ${about.made.slice(0, 16).replace('T', ' ')} UTC. Other companies stay as they are. To go ahead, add --yes`)
    const id = quote(about.company.id)
    const known = new Map(now.tables.map((t) => [t.name, t]))
    if (about.tables.some((t) => !known.has(t.name) || String(t.columns) !== String(known.get(t.name).columns))) throw new Error('This file does not fit the tables of the app.')

    if (sql(`SELECT count(*) FROM platform.company WHERE id = ${id};`) !== '0') {
      const before = await save(about.company.id)
      console.log(`How it is now is saved first, in ${before.folder}`)
    }
    const running = spawnSync('docker', ['compose', '--profile', 'full', 'ps', '--services', '--status', 'running'], { cwd: root, encoding: 'utf8' }).stdout.split(/\s+/).filter((s) => ['web', 'backend', 'files'].includes(s))
    if (running.length) await compose('--profile', 'full', 'stop', ...running)
    try {
      await clean()
      await compose('cp', join(folder, 'data.tar.gz'), 'db:/tmp/company.tar.gz')
      await inDb('mkdir', '/tmp/company')
      await inDb('tar', '-C', '/tmp/company', '-xzf', '/tmp/company.tar.gz')
      sql(['BEGIN;', 'SET LOCAL session_replication_role = replica;',
        `CREATE TEMP TABLE people ON COMMIT DROP AS SELECT ${now.user} FROM platform.app_user WHERE false;`,
        `COPY people (${now.user}) FROM '/tmp/company/people.copy';`,
        // Somebody in several companies has one account. It stays as it is today.
        `INSERT INTO platform.app_user (${now.user}) SELECT ${now.user} FROM people ON CONFLICT DO NOTHING;`,
        `DO $$ DECLARE who text; BEGIN SELECT string_agg(email::text, ', ') INTO who FROM people p WHERE NOT EXISTS (SELECT 1 FROM platform.app_user u WHERE u.id = p.id);
           IF who IS NOT NULL THEN RAISE EXCEPTION 'These email addresses belong to newer accounts: %. Change them there first.', who; END IF; END $$;`,
        ...now.tables.filter((t) => !LEFT_ALONE.includes(t.name)).map((t) => `DELETE FROM ${t.name} WHERE company_id = ${id};`),
        `DELETE FROM platform.company WHERE id = ${id};`, `COPY platform.company (${now.company}) FROM '/tmp/company/company.copy';`,
        // Work that was due before now has been done, such as emails. Only what is still to come is planned again.
        ...about.tables.map((t) => `COPY ${t.name} (${t.columns}) FROM '/tmp/company/${t.name.replaceAll('"', '')}.copy' WHERE company_id = ${id}${t.name === 'platform.job' ? ' AND run_at > now()' : ''};`), 'COMMIT;'].join('\n'))
      const place = `/files/${BUCKET}/${about.company.id}`
      await inFiles(folder, 'bash', '-c', `mkdir -p ${place} && find ${place} -mindepth 1 -delete && tar -C ${place} -xzf /backup/files.tar.gz`)
    } finally {
      await clean()
      if (running.length) await compose('--profile', 'full', 'up', '--wait', '--no-build', '--no-recreate', ...running)
    }
    return about
  }
  return { save, restore }
}
