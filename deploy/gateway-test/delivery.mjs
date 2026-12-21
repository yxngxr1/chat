import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { on, once } from 'node:events';
import WebSocket from 'ws';
import { gateway, origin } from './http.mjs';

// The legacy Chat profile has no publisher. Keep its independent Delivery probe.
function publish(user, type) {
  const key = createHash('sha256').update(user.iss).update('\0').update(user.sub).digest('hex');
  const event = { type, eventId: randomUUID(), chatId: 7, ...(type === 'read'
    ? { readPosition: 121 } : { messageId: 42, position: 121, version: 1 }) };
  execFileSync('kubectl', ['-n', 'vtelegramme-local', 'exec', '-i', 'deployment/chat-redis',
    '--', 'redis-cli', '-x', 'PUBLISH', 'chat:test:v1:user:' + key],
  { input: JSON.stringify(event), timeout: 10000 });
  return event;
}

async function checkPublisher(http, a, b, first, other) {
  const member = JSON.parse((await http('/api/users/me', 200, { token: b.jwt })).text);
  async function send(chatType, userIds) {
    const post = async (path, body) => JSON.parse((await http(path, 200, { token: a.jwt, body })).text);
    const chat = await post('/api/chats', { chatType, userIds });
    const message = await post('/api/messages/chat/' + chat.id, { content: 'private-' + randomUUID() });
    const frame = await first();
    assert.ok(Number.isSafeInteger(message.id));
    const eventId = execFileSync('kubectl', ['-n', 'vtelegramme-local', 'exec', '-i', 'chat-db-0',
      '--', 'sh', '-ec', 'psql -XAt -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'], {
      input: `SELECT event_id FROM message_outbox WHERE message_id=${message.id} AND type='message.created';`,
      encoding: 'utf8', timeout: 10000,
    }).trim();
    assert.deepEqual(frame, { type: 'message.created', eventId, chatId: chat.id,
      messageId: message.id, position: 1, version: 1 });
    assert.equal(message.createdPosition, frame.position);
    return frame;
  }
  // Both sockets were ready before SELF. Any leaked frame would precede PRIVATE on the second socket.
  const self = await send('SELF', []);
  const shared = await send('PRIVATE', [member.id]);
  assert.deepEqual(await other(), shared);
  const path = '/api/messages/chat/' + shared.chatId;
  const mark = (messageId, status = 204) => http(path + '/read', status,
    { token: b.jwt, method: 'PUT', body: { messageId } });
  const state = async token => JSON.parse((await http(path + '/receipts', 200, { token })).text);
  assert.equal((await state(b.jwt)).readPosition, 0);
  await http('/api/messages/chat/' + self.chatId + '/receipts', 403, { token: b.jwt });
  await http('/api/messages/chat/' + self.chatId + '/read', 403,
    { token: b.jwt, method: 'PUT', body: { messageId: self.messageId } });
  await mark(self.messageId, 404);
  await mark(shared.messageId);
  const read = await first();
  assert.deepEqual(await other(), read);
  assert.deepEqual(Object.keys(read).sort(), ['chatId', 'eventId', 'readPosition', 'type']);
  assert.equal(read.type, 'read');
  assert.equal(read.chatId, shared.chatId);
  assert.equal(read.readPosition, shared.position);
  await mark(shared.messageId);
  assert.equal((await state(b.jwt)).unreadCount, 0);
  assert.equal((await state(a.jwt)).participants.find(p => p.userId === member.id).readPosition, shared.position);
  const persisted = execFileSync('kubectl', ['-n', 'vtelegramme-local', 'exec', '-i', 'chat-db-0',
    '--', 'sh', '-ec', 'psql -XAt -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'], {
    input: `SELECT event_id FROM message_outbox WHERE chat_id=${shared.chatId} AND type='read';`,
    encoding: 'utf8', timeout: 10000,
  }).trim();
  assert.equal(persisted, read.eventId, 'Repeat must leave exactly one stored read event');
  console.log('PASS REST → outbox → Redis → WSS, matching IDs, isolated SELF, shared PRIVATE, persisted read and repeat');
}

export async function checkDelivery(dir, a, b) {
  assert.notEqual(a.sub, b.sub);
  const { tls, http } = gateway(dir);
  const clients = [];
  const signal = AbortSignal.timeout(30000);
  async function connect(user, clientOrigin) {
    const socket = new WebSocket('wss://chat.localhost:8443/ws/events', {
      ...tls, origin: clientOrigin, handshakeTimeout: 5000,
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
    if (process.env.PROFILE === 'oidc') {
      const first = await connect(a, origin);
      const other = await connect(b, origin);
      await checkPublisher(http, a, b, first, other);
      return;
    }
    const a1 = await connect(a);
    const a2 = await connect(a, origin);
    const other = await connect(b, origin);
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
