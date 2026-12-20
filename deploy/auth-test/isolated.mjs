// Run from the repository root with a built chat.jar. Uses only disposable loopback services.
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:net';
import { resolve } from 'node:path';
import { randomBytes } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import { chromium } from 'playwright';

export const random = () => randomBytes(32).toString('base64url');
export const browser = () => chromium.launch({ channel: 'chrome', headless: true });
export const root = resolve(import.meta.dirname, '../..');
const containers = [];
const processes = new Set();

function docker(args, variables = {}) {
  return execFileSync('docker', args, { cwd: root, env: { ...process.env, ...variables }, stdio: ['ignore', 'pipe', 'pipe'], encoding: 'utf8' }).trim();
}

function start(image, port, variables, args = [], options = []) {
  const env = Object.keys(variables).flatMap(name => ['-e', name]);
  const id = docker(['run', '-d', '--rm', '-p', '127.0.0.1::' + port, ...env, ...options, image, ...args], variables);
  containers.push(id);
  return docker(['port', id, String(port)]).split(':').pop();
}

export async function waitFor(test, seconds = 90) {
  for (let i = 0; i < seconds * 5; i++) {
    if (await test()) return;
    await sleep(200);
  }
  throw new Error('Timed out waiting for isolated service');
}

export async function freePort() {
  const listener = createServer().listen(0, '127.0.0.1');
  await once(listener, 'listening');
  const port = listener.address().port;
  listener.close();
  await once(listener, 'close');
  return port;
}

export async function keycloak(adminPassword) {
  const port = start('quay.io/keycloak/keycloak:26.8.2@sha256:8671e6d0c04be1cbad611282a4f01180c548af08a2b028686b00245e90c24406',
    8080, { KC_BOOTSTRAP_ADMIN_USERNAME: 'admin', KC_BOOTSTRAP_ADMIN_PASSWORD: adminPassword },
    ['start-dev', '--import-realm'], ['-v', root + '/deploy/chart/vtelegramme-realm.json:/opt/keycloak/data/import/vtelegramme-realm.json:ro']);
  const server = 'http://127.0.0.1:' + port;
  await waitFor(() => fetch(server + '/realms/vtelegramme/.well-known/openid-configuration')
    .then(r => r.ok, () => false));
  return server;
}

export async function database() {
  const credentials = { POSTGRES_USER: 'chat', POSTGRES_DB: 'chat', POSTGRES_PASSWORD: random() };
  const port = start('postgres:17.9', 5432, credentials);
  const id = containers.at(-1);
  await waitFor(() => {
    try {
      docker(['exec', id, 'pg_isready', '-h', '127.0.0.1', '-U', 'chat']);
      return true;
    } catch { return false; }
  });
  return { ...credentials, DB_SERVER: '127.0.0.1:' + port };
}

export function sql(query, db = 'chat') {
  return docker(['exec', containers.at(-1), 'psql', '-XAt', '-v', 'ON_ERROR_STOP=1', '-U', 'chat', '-d', db, '-c', query]);
}

export async function chat(settings, jar = resolve(root, 'backend/chat/build/libs/chat.jar')) {
  const port = await freePort();
  const url = 'http://127.0.0.1:' + port;
  const child = spawn('java', ['-jar', jar], {
    cwd: root, stdio: ['ignore', 'pipe', 'ignore'],
    env: { PATH: process.env.PATH, SERVER_PORT: String(port), SERVER_ADDRESS: '127.0.0.1', ...settings }
  });
  child.stdout.on('data', data => {
    for (const [line] of data.toString().matchAll(/(?:Account deletion pending|HTTP request failed): [a-zA-Z]+/g)) {
      console.warn(line);
    }
  });
  processes.add(child);
  child.on('exit', () => processes.delete(child));
  await waitFor(() => {
    if (child.exitCode !== null) throw new Error('Chat startup failed');
    return fetch(url + '/v3/api-docs').then(r => r.ok, () => false);
  });
  return url;
}

export async function stopChat() {
  await Promise.all([...processes].map(async child => {
    const exit = once(child, 'exit');
    child.kill('SIGTERM');
    await exit;
  }));
}

export async function cleanup() {
  await stopChat();
  for (const id of containers.reverse()) {
    try { docker(['stop', '-t', '3', id]); }
    catch { console.warn('Check the temporary container', id); }
  }
}
