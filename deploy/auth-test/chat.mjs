import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import { provision } from '../configure-deletion.mjs';
import { readFileSync } from 'node:fs';
import { browser, chat, cleanup, database, keycloak, random, sql, stopChat, waitFor } from './isolated.mjs';

const password = random();
const secret = random();
const redirect = 'http://localhost:8081/';
let chrome;

async function exchange(issuer, form, expected = 200) {
  const response = await fetch(issuer + '/protocol/openid-connect/token', {
    method: 'POST', body: new URLSearchParams(form)
  });
  assert.equal(response.status, expected);
  return response.json();
}

async function login(issuer, username) {
  const page = await chrome.newPage();
  const verifier = random();
  const state = random();
  const url = new URL(issuer + '/protocol/openid-connect/auth');
  url.search = new URLSearchParams({
    response_type: 'code', client_id: 'chat-web', redirect_uri: redirect, scope: 'openid', state,
    code_challenge_method: 'S256', code_challenge: createHash('sha256').update(verifier).digest('base64url')
  });
  // Fulfil the callback locally, without contacting any existing UI on port 8081.
  await page.route(redirect + '**', route => route.fulfill({ status: 200, body: 'OK' }));
  await page.goto(url.href);
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(password);
  await page.locator('#kc-login').click();
  await page.waitForURL(redirect + '**');
  const params = new URL(page.url()).searchParams;
  assert.ok(params.get('state') === state && params.has('code'));
  await page.close();
  return exchange(issuer, { grant_type: 'authorization_code', client_id: 'chat-web',
    redirect_uri: redirect, code: params.get('code'), code_verifier: verifier });
}

const claims = token => JSON.parse(Buffer.from(token.access_token.split('.')[1], 'base64url'));

try {
  const server = await keycloak(password);
  const issuer = server + '/realms/vtelegramme';
  const bootstrap = () => exchange(server + '/realms/master', {
    grant_type: 'password', client_id: 'admin-cli', username: 'admin', password
  });
  let admin = await bootstrap();
  async function manage(path, method = 'GET', body) {
    const result = await fetch(server + '/admin/realms/vtelegramme' + path, {
      method, headers: { Authorization: 'Bearer ' + admin.access_token, 'Content-Type': 'application/json' },
      body: body && JSON.stringify(body)
    });
    assert.ok(result.ok, method + ' on test realm returned ' + result.status);
    if (method === 'GET') return result.json();
    return result.headers.get('location')?.split('/').pop();
  }
  await provision(server, admin.access_token, secret);
  // Reproduce an existing AUTH-01 realm without the new client.
  const [imported] = await manage('/clients?clientId=chat-deletion');
  await manage('/clients/' + imported.id, 'DELETE');
  for (let i = 0; i < 2; i++) await provision(server, admin.access_token, secret);
  const service = await exchange(issuer, {
    grant_type: 'client_credentials', scope: 'kc-admin-api', client_id: 'chat-deletion', client_secret: secret
  });
  assert.deepEqual(claims(service).resource_access['realm-management'].roles, ['manage-users']);
  console.log('PASS service account and repeated provisioning');
  chrome = await browser();
  const settings = { ...await database(), LOGGING_LEVEL_COM_SSAU_CHAT: 'WARN', CHAT_KEYCLOAK_ISSUER: issuer,
    CHAT_KEYCLOAK_SERVER: server, CHAT_KEYCLOAK_REALM: 'vtelegramme', CHAT_KEYCLOAK_CLIENT_SECRET: secret, CHAT_DELETE_INTERVAL_MS: '1000' };
  let api = await chat(settings);
  const create = username => manage('/users', 'POST', { username, enabled: true, email: username + '@example.test',
    emailVerified: true, firstName: 'Test', lastName: 'Member', credentials: [{ type: 'password', value: password }] });
  const request = async (token, method, path, status = 200, body) => {
    const response = await fetch(api + '/api/' + path, { method,
      headers: { Authorization: 'Bearer ' + token.access_token, 'Content-Type': 'application/json' },
      body: body && JSON.stringify(body) });
    assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status);
    if (method === 'GET' || method === 'POST') return response.json();
  };
  const sub = await create('member');
  const svc = claims(service);
  assert.ok(svc.scope.split(' ').includes('kc-admin-api'));
  assert.ok(svc.aud.includes(server + '/admin/realms/vtelegramme'));
  const permissions = await fetch(server + '/admin/realms/vtelegramme/users/' + sub, {
    headers: { Authorization: 'Bearer ' + service.access_token }
  });
  assert.equal(permissions.status, 200);
  const unscoped = await exchange(issuer, {
    grant_type: 'client_credentials', client_id: 'chat-deletion', client_secret: secret
  });
  const denied = await fetch(server + '/admin/realms/vtelegramme/users/' + sub, {
    headers: { Authorization: 'Bearer ' + unscoped.access_token }
  });
  assert.equal(denied.status, 401);
  const adminId = await create('manager');
  const one = await login(issuer, 'member');
  const two = await login(issuer, 'member');
  assert.equal(claims(one).sub, sub);
  assert.notEqual(claims(one).sid, claims(two).sid);
  const me = await request(one, 'GET', 'users/me');
  assert.equal((await request(two, 'GET', 'users/me')).id, me.id);
  const before = await login(issuer, 'manager');
  await request(before, 'DELETE', 'users/' + me.id, 403);
  admin = await bootstrap();
  const role = await manage('/roles/chat-admin');
  await manage('/users/' + adminId + '/role-mappings/realm', 'POST', [role]);
  const manager = await login(issuer, 'manager');
  const actual = claims(manager);
  assert.ok(actual.realm_access.roles.includes('chat-user'));
  assert.ok(actual.realm_access.roles.includes('chat-admin'));
  assert.equal(actual.iss, issuer);
  assert.ok(actual.aud.includes('chat-api'));
  const managerProfile = await request(manager, 'GET', 'users/me');
  assert.ok((await request(manager, 'GET', 'users/my_role')).includes('ROLE_ADMIN'));
  const group = await request(one, 'POST', 'chats', 200, { chatType: 'GROUP', userIds: [managerProfile.id] });
  const history = 'messages/chat/' + group.id;
  await request(one, 'POST', history, 200, { content: 'history' });
  await sleep(1100);
  await manage('/users/' + sub, 'PUT', { username: 'renamed', email: 'new@example.test' });
  const renamed = await login(issuer, 'renamed');
  const updated = await request(renamed, 'GET', 'users/me');
  assert.equal(updated.id, me.id);
  assert.equal(updated.email, 'new@example.test');
  assert.equal((await request(one, 'GET', 'users/me')).username, 'renamed');
  console.log('PASS real PKCE, two sessions, profile and role changes');
  await request(manager, 'DELETE', 'users/' + me.id);
  await request(manager, 'DELETE', 'users/' + me.id);
  for (const session of [one, two, renamed]) {
    await request(session, 'GET', history + '/all', 401);
    await exchange(issuer, { grant_type: 'refresh_token', client_id: 'chat-web', refresh_token: session.refresh_token }, 400);
  }
  assert.equal((await request(manager, 'GET', history + '/all')).length, 1);
  // Simulate a crash after a successful external DELETE, before the final database commit.
  sql("ALTER TABLE app_user ADD CONSTRAINT fail_final CHECK (state <> 'DELETED') NOT VALID");
  await request(manager, 'DELETE', 'users/me', 500);
  await request(manager, 'GET', 'users/me', 401);
  assert.equal(sql("SELECT count(*) FROM app_user WHERE state='DELETE_PENDING'"), '1');
  await stopChat();
  const guard = readFileSync(new URL('../check-v2-rollback.sql', import.meta.url), 'utf8');
  assert.throws(() => sql(guard), /V2 restore forbidden/);
  sql("ALTER TABLE app_user DROP CONSTRAINT fail_final");
  sql("UPDATE app_user SET retry_at=now() WHERE state='DELETE_PENDING'");
  api = await chat(settings);
  await waitFor(() => sql("SELECT count(*) FROM app_user WHERE state='DELETE_PENDING'") === '0', 10);
  assert.equal(sql("SELECT count(*) FROM app_user WHERE state='DELETED'"), '2');
  console.log('PASS rollback gate, retry after restart and confirmed absence');
  await request(manager, 'GET', 'users/me', 401);
  await exchange(issuer, { grant_type: 'refresh_token', client_id: 'chat-web', refresh_token: manager.refresh_token }, 400);
  console.log('PASS both deletions, protected history and refresh revocation');
} finally {
  await chrome?.close();
  await cleanup();
}
