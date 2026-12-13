import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { basename, join, resolve } from 'node:path';

const mode = process.argv[2];
if (!['update', 'check'].includes(mode)) throw new Error('Expected update or check');

const contracts = resolve(import.meta.dirname, '..');
const backend = resolve(contracts, '../chat');
const web = resolve(contracts, '../../frontend/web');
const cache = join(contracts, 'build');
const readJson = file => JSON.parse(readFileSync(file, 'utf8'));
const run = (cmd, args, cwd = contracts) => execFileSync(cmd, args, { cwd, stdio: 'inherit' });

function generator(tmp) {
  const version = readJson(join(web, 'openapitools.json'))['generator-cli'].version;
  const digest = '33e7dfa7a1f04d58405ee12ae19e2c6fc2a91497cf2e56fa68f1875a95cbf220';
  const name = `openapi-generator-cli-${version}.jar`;
  const jar = join(cache, name);
  const file = existsSync(jar) ? jar : join(tmp, name);
  if (file !== jar) {
    run('curl', ['-fsS', '--retry', '2', '-o', file,
      `https://repo.maven.apache.org/maven2/org/openapitools/openapi-generator-cli/${version}/${name}`]);
  }
  if (createHash('sha256').update(readFileSync(file)).digest('hex') !== digest) {
    throw new Error(`Unexpected SHA-256 for ${name}. Check the pinned version and checksum.`);
  }
  if (file !== jar) renameSync(file, jar);
  return (...args) => run('java', ['-jar', jar, ...args]);
}

// Property order is visible in generated TypeScript. Preserve it and all array order.
function canonical(value, field) {
  if (Array.isArray(value)) return value.map(item => canonical(item));
  if (value === null || typeof value !== 'object') return value;
  const keys = Object.keys(value);
  if (field !== 'properties') keys.sort();
  return Object.fromEntries(keys.map(key => [key, canonical(value[key], key)]));
}

function exportApi(output) {
  // Testcontainers does not read the active Docker CLI context on Colima.
  if (!process.env.DOCKER_HOST && process.platform === 'darwin') {
    const host = execFileSync('docker', ['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], { encoding: 'utf8' }).trim();
    if (host.startsWith('unix://') && host.includes('/.colima/')) {
      process.env.DOCKER_HOST = host;
      process.env.TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE ??= '/var/run/docker.sock';
    }
  }
  run('sh', ['gradlew', 'exportOpenApi'], backend);
  const spec = readJson(join(backend, 'build/contracts/openapi.json'));
  writeFileSync(output, JSON.stringify(canonical(spec), null, 2) + '\n');
}

function checkMatch(saved, actual) {
  try {
    run('git', ['diff', '--no-index', '--stat', '--exit-code', '--', saved, actual]);
  } catch (error) {
    if (error.status !== 1) throw error;
    throw new Error(`${saved} is out of date. Run make contracts-update and review the diff.`);
  }
}

function buildWeb(copy) {
  // Build next to the fresh client without replacing the developer's dependencies.
  const excluded = new Set(['node_modules', 'dist', '.angular', '.vscode', '.env', '.git']);
  cpSync(web, copy, {
    recursive: true,
    filter: path => path !== join(web, 'src/app/api') && !excluded.has(basename(path)),
  });
  run('npm', ['ci', '--prefer-offline', '--no-audit', '--no-fund'], copy);
  run('npm', ['run', 'build'], copy);
}

mkdirSync(cache, { recursive: true });
const tmp = mkdtempSync(join(cache, 'generate-'));
const snapshot = join(contracts, 'openapi.json');
const client = join(web, 'src/app/api');
const freshSpec = join(tmp, 'openapi.json');
const freshClient = join(tmp, 'web/src/app/api');
try {
  const cli = generator(tmp);
  exportApi(freshSpec);
  cli('validate', '-i', freshSpec);
  cli('generate', '-i', freshSpec, '-g', 'typescript-angular', '-o', freshClient);
  if (mode === 'check') {
    checkMatch(snapshot, freshSpec);
    checkMatch(client, freshClient);
    cli('validate', '-i', 'planned/openapi.yaml');
    run(process.execPath, ['tools/validate.mjs', join(backend, 'build/contracts/samples.json')]);
    buildWeb(join(tmp, 'web'));
  } else {
    // Replace the generated tree as a unit so obsolete services disappear.
    const previous = join(tmp, 'previous');
    if (existsSync(client)) renameSync(client, previous);
    try {
      renameSync(freshClient, client);
      renameSync(freshSpec, snapshot);
    } catch (error) {
      if (existsSync(client)) renameSync(client, freshClient);
      if (existsSync(previous)) renameSync(previous, client);
      throw error;
    }
  }
  console.log(`contracts-${mode}: OK`);
} finally {
  rmSync(tmp, { recursive: true, force: true });
}
