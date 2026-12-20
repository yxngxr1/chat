import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { once } from 'node:events';
import { resolve } from 'node:path';
import { chat, cleanup, database, random, root, sql, stopChat } from './isolated.mjs';

const guard = readFileSync(resolve(root, 'deploy/check-v2-rollback.sql'), 'utf8');
const previous = resolve(root, 'build/auth02-v2/backend/chat/build/libs/chat.jar');
const password = random();
const jwt = random();
const user = { username: 'prior', email: 'prior@example.test', password };
const config = { JWT_ACCESS_TOKEN_EXPIRATION: '240', JWT_REFRESH_TOKEN_EXPIRATION: '480', JWT_SECRET_KEY: jwt };
async function call(host, method, path, body, token, status = 200) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  const r = await fetch(host + '/api/' + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  assert.equal(r.status, status);
  if (method !== 'DELETE' && status === 200) return r.json();
}

async function oldSocketDenied(host, token) {
  const socket = new WebSocket(host.replace('http:', 'ws:') + '/ws/websocket', ['v12.stomp']);
  const close = once(socket, 'close', { signal: AbortSignal.timeout(6000) });
  const frames = [];
  socket.onmessage = event => frames.push(event.data.split('\n')[0]);
  await once(socket, 'open');
  socket.send('CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer ' + token + '\n\n\0');
  await close;
  assert.ok(!frames.includes('CONNECTED'));
}

try {
  const db = await database();
  const old = { ...db, ...config };
  const a = await chat(old, previous);
  const b = await chat(old, previous);
  const initial = await call(a, 'POST', 'users', user);
  const profile = await call(b, 'GET', 'users/me', null, initial.accessToken);
  const group = await call(a, 'POST', 'chats', { chatType: 'SELF' }, initial.accessToken);
  await call(b, 'POST', 'messages/chat/' + group.id, { content: 'v2' }, initial.accessToken);
  const events = 'SELECT event_id,chat_id,position,version FROM message_change JOIN message_outbox USING(event_id,chat_id,position,version)';
  const snapshot = sql(events);
  assert.ok(snapshot);
  assert.throws(() => sql(guard));
  await stopChat();
  sql(guard);
  sql('CREATE DATABASE snapshot TEMPLATE chat', 'postgres');
  sql('CREATE DATABASE restored TEMPLATE snapshot', 'postgres');
  assert.equal(sql(events, 'restored'), snapshot);
  const restored = await chat({ ...old, POSTGRES_DB: 'restored' }, previous);
  assert.equal((await call(restored, 'GET', 'users/me', null, initial.accessToken)).id, profile.id);
  await stopChat();
  console.log('PASS two V2 replicas stopped and offline snapshot restored');

  const settings = { ...old, SPRING_PROFILES_ACTIVE: 'legacy-auth' };
  sql('CREATE INDEX uq_local_username ON app_user(created_at)');
  await assert.rejects(chat(settings), /startup failed/);
  assert.equal(sql("SELECT max(version) FROM flyway_schema_history WHERE success"), '2');
  sql('DROP INDEX uq_local_username');
  const current = await chat(settings);
  const peer = await chat(settings);
  assert.equal(sql(events), snapshot);
  const access = (await call(current, 'POST', 'auth/access_token', { username: user.username, password })).accessToken;
  assert.equal((await call(peer, 'GET', 'users/me', null, access)).id, profile.id);
  await call(current, 'PUT', 'users', { username: 'changed', email: 'changed@example.test' }, access);
  await call(peer, 'POST', 'users', user);
  for (const token of [initial.accessToken, initial.refreshToken]) {
    await call(current, 'GET', 'users/me', null, token, 401);
    await oldSocketDenied(peer, token);
  }
  await call(peer, 'DELETE', 'users/me', null, access);
  await stopChat();
  assert.throws(() => sql(guard), /V2 restore forbidden/);
  const restarted = await chat(settings);
  await call(restarted, 'GET', 'users/me', null, access, 401);
  assert.equal(sql(events), snapshot);
  console.log('PASS failed DDL rollback, V3 continuity, old HTTP and STOMP rejection, restore guard and restart');
} finally {
  await cleanup();
}
