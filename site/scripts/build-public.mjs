// Builds the public website with its real addresses, and checks the result.
import { spawnSync } from 'node:child_process';

const env = {
  ...process.env,
  SITE_URL: 'https://modulyard.baniamin.com',
  PUBLIC_SITE_INDEXABLE: 'true',
  PUBLIC_SOURCE_URL: 'https://github.com/MasterBen00/modulyard',
};
for (const script of ['build', 'check:release']) {
  const { status } = spawnSync(`npm run ${script}`, { env, stdio: 'inherit', shell: true });
  if (status) process.exit(status);
}
