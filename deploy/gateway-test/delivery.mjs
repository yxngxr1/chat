import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { on, once } from 'node:events';
import { readFileSync } from 'node:fs';
import WebSocket from 'ws';

// The publisher in Chat comes in PUB-01. Use the private k3d kubeconfig from auth-smoke.
function publish(user, type) {
  const key = createHash('sha256').update(user.iss).update('\0').update(user.sub).digest('hex');
  const event = { type, eventId: randomUUID(), chatId: 7, ...(type === 'read'
    ? { readPosition: 121 } : { messageId: 42, position: 121, version: 1 }) };
  execFileSync('kubectl', ['-n', 'vtelegramme-local', 'exec', '-i', 'deployment/chat-redis',
    '--', 'redis-cli', '-x', 'PUBLISH', 'chat:test:v1:user:' + key],
  { input: JSON.stringify(event), timeout: 10000 });
  return event;
}

export async function checkDelivery(dir, a, b) {
  assert.notEqual(a.sub, b.sub);
  const clients = [];
  const signal = AbortSignal.timeout(30000);
  async function connect(user, origin) {
    const socket = new WebSocket('wss://chat.localhost:8443/ws/events', {
      ca: readFileSync(dir + '/chat.crt'), origin, handshakeTimeout: 5000,
      family: 4, lookup: (_name, _options, callback) => callback(null, '127.0.0.1', 4),
    });
    clients.push(socket);
    // Keep all frames, including unexpected ones between two assertions.
    const messages = on(socket, 'message', { signal, close: ['close'] });
    const next = async () => {
      const { value, done } = await messages.next();
      assert.ok(!done, 'socket closed prematurely');
      return JSON.parse(value[0].toString());
    };
    await once(socket, 'open', { signal });
    socket.send(JSON.stringify({ type: 'auth', protocol: 1, token: user.jwt }));
    assert.deepEqual(await next(), { type: 'ready', protocol: 1 });
    return next;
  }
  try {
    const a1 = await connect(a);
    const a2 = await connect(a, 'https://chat.localhost:8443');
    const other = await connect(b, 'https://chat.localhost:8443');
    const message = publish(a, 'message.created');
    const read = publish(b, 'read');
    assert.deepEqual(await a1(), message);
    assert.deepEqual(await a2(), message);
    assert.deepEqual(await other(), read);
    clients[0].close();
    await once(clients[0], 'close', { signal });
    const followup = publish(a, 'read');
    assert.deepEqual(await a2(), followup);
    console.log('PASS WSS through Gateway, Keycloak, Redis, isolated accounts and second device');
  } finally {
    for (const ws of clients) ws.terminate();
  }
}
