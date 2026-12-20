import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { auth, gateway, origin } from './http.mjs';
import WebSocket from 'ws';

const [, , directory, profile] = process.argv;
const events = 'wss://chat.localhost:8443/ws/events';
const test = profile === 'test' || profile === 'oidc';
const { tls, keycloak, http } = gateway(directory, test);

function handshake(url, expected, options = {}) {
  const path = new URL(url).pathname;
  return new Promise((resolve, reject) => {
    const socket = new WebSocket(url, {
      ...(url.startsWith('wss:') && tls),
      origin,
      handshakeTimeout: 10000,
      ...options,
    });
    socket.once('error', reject);
    socket.once('unexpected-response', (upgrade, response) => {
      // Handling the rejection ourselves disables ws's automatic socket cleanup.
      upgrade.destroy();
      const code = response.statusCode;
      if (code !== expected) return reject(new Error(path + ' returned ' + code + ', expected ' + expected));
      console.log(code, path);
      resolve();
    });
    socket.once('open', () => {
      if (expected !== 101) {
        socket.terminate();
        reject(new Error('Unexpected upgrade at ' + path));
        return;
      }
      console.log(101, path);
      resolve(socket);
    });
  });
}

async function frame(socket) {
  const [data] = await once(socket, 'message', { signal: AbortSignal.timeout(10000) });
  return data.toString();
}

async function checkLegacy(token) {
  const info = await http('/ws/info', 200);
  assert.equal(JSON.parse(info.text).websocket, true);
  const session = randomBytes(8).toString('hex');
  const url = 'wss://chat.localhost:8443/ws/000/' + session + '/websocket';
  // SockJS may send the opening frame in the same packet as the upgrade.
  const socket = new WebSocket(url, { ...tls, origin, handshakeTimeout: 10000 });
  try {
    assert.equal(await frame(socket), 'o');
    const connected = frame(socket);
    const command = 'CONNECT\naccept-version:1.2\nhost:chat.localhost\nAuthorization:Bearer ' + token + '\n\n\0';
    socket.send(JSON.stringify([command]));
    const reply = await connected;
    assert.ok(reply.startsWith('a[') && JSON.parse(reply.slice(1))[0].startsWith('CONNECTED\n'),
      'STOMP CONNECT failed');
    console.log('PASS SockJS STOMP CONNECTED');
  } finally {
    socket.close();
  }
}

async function checkRejection(code, token) {
  const socket = await handshake(events, 101);
  try {
    const reply = frame(socket);
    const closed = once(socket, 'close', { signal: AbortSignal.timeout(12000) });
    if (token) socket.send(JSON.stringify({ type: 'auth', protocol: 1, token }));
    const result = JSON.parse(await reply);
    assert.ok(result.type === 'error' && result.code === code, 'Unexpected auth response');
    await closed;
    console.log('PASS', code);
  } finally {
    socket.terminate();
  }
}

const page = await http('/', 200);
assert.ok(page.text.includes('<app-root'));
assert.ok((await http('/runtime-config.js', 200)).text.includes('window.location.origin'));
assert.ok(JSON.parse((await http('/v3/api-docs', 200)).text).openapi);
const denied = await http('/api/users/me', 401);
assert.equal(denied.headers['www-authenticate'], 'Bearer');
assert.match(denied.headers['content-type'], /^application\/problem\+json/);
assert.equal(JSON.parse(denied.text).code, 'authentication_required');
if (profile !== 'oidc') {
  const username = 'gw' + randomBytes(6).toString('hex');
  const user = await http('/api/users', 200, {
    body: { username, email: username + '@example.test', password: randomBytes(16).toString('hex') },
  });
  const token = JSON.parse(user.text).accessToken;
  assert.ok(token);
  assert.equal(JSON.parse((await http('/api/users/me', 200, { token })).text).username, username);
  await checkLegacy(token);
}
for (const path of ['/actuator/health/readiness', '/actuator/health/liveness', '/ws/events']) {
  await http(path, 404);
}

for (const path of ['/api/users/me', '/v3/api-docs', '/ws/events/', '/ws/events/extra']) {
  await handshake('wss://chat.localhost:8443' + path, 404);
}
for (const proto of ['wss', 'https']) {
  await handshake('ws://127.0.0.1:8081/ws/events', 404, {
    headers: { Forwarded: 'proto=https', 'X-Forwarded-Proto': proto },
  });
}
if (test) {
  const issuer = '/realms/vtelegramme';
  const discovery = await http(issuer + '/.well-known/openid-configuration', 200, { base: auth });
  assert.equal(JSON.parse(discovery.text).issuer, auth + issuer);
  await http('/api/users/me', 404, { base: auth });
  await handshake('wss://auth.localhost:8443/ws/events', 404, keycloak);
  await handshake(events, 404, { origin: 'https://invalid.test' });
  await handshake(events + '?probe=1', 404);
  await checkRejection('unauthorized', 'invalid');
  await checkRejection('auth_timeout');
} else {
  await handshake(events, 404);
}
