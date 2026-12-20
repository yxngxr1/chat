import assert from 'node:assert/strict';
import { resolve } from 'node:path';
import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';
import { once } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { browser, chat, cleanup, database, random, root, waitFor } from './isolated.mjs';

let web;
const password = random();
const draft = 'text survives reconnect';
const token = page => page.evaluate(() => localStorage.getItem('accessToken'));
const claims = jwt => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url'));
let chrome;

async function login(page, name) {
  await page.locator('input[name=username]:visible').fill(name);
  await page.locator('input[name=password]:visible').fill(password);
  await page.locator('button[type=submit]:visible').click();
  await page.locator('.profile-wrapper').waitFor();
}

async function edit(page, name) {
  await page.locator('.profile-wrapper button').click();
  await page.locator('button.edit-toggle').click();
  await page.locator('mat-dialog-content input').first().fill(name);
  await page.getByText('Сохранить', { exact: true }).click();
}

try {
  let api;
  const dist = resolve(root, 'frontend/web/dist/chat-web/browser');
  web = createServer((request, response) => {
    const path = new URL(request.url, 'http://127.0.0.1').pathname;
    const types = { js: 'text/javascript', css: 'text/css', ico: 'image/x-icon', html: 'text/html' };
    const file = path === '/' ? 'index.html' : path.slice(1);
    if (!/^[a-zA-Z0-9._-]+\.(js|css|ico|html)$/.test(file)) return response.writeHead(404).end();
    response.setHeader('content-type', types[file.split('.').pop()]);
    if (file === 'runtime-config.js') return response.end('window.chatApiUrl = "' + api + '";');
    try { response.end(readFileSync(resolve(dist, file))); } catch { response.writeHead(404).end(); }
  }).listen(0, '127.0.0.1');
  await once(web, 'listening');
  const origin = 'http://127.0.0.1:' + web.address().port;
  api = await chat({ ...await database(), CHAT_CLIENT_ORIGINS: origin, SPRING_PROFILES_ACTIVE: 'legacy-auth', JWT_SECRET_KEY: random(),
    JWT_ACCESS_TOKEN_EXPIRATION: '18', JWT_REFRESH_TOKEN_EXPIRATION: '60' });
  const call = async (path, body, jwt) => {
    const headers = { 'Content-Type': 'application/json' };
    if (jwt) headers.Authorization = 'Bearer ' + jwt;
    const r = await fetch(api + '/api/' + path, { method: body ? 'POST' : 'GET', headers, body: JSON.stringify(body) });
    assert.equal(r.status, 200);
    return r.json();
  };
  for (const username of ['member', 'other']) await call('users', { username, password, email: username + '@example.test' });
  chrome = await browser();
  const context = await chrome.newContext();
  context.setDefaultTimeout(10000);
  await context.route(/^https:\/\//, route => route.abort());
  const page = await context.newPage();
  let subscriptions = 0;
  let sent = 0;
  page.on('websocket', socket => socket.on('framesent', frame => {
    if (frame.payload.includes('SUBSCRIBE')) subscriptions++;
    if (frame.payload.includes('SEND')) sent++;
  }));
  await page.goto(origin);
  await login(page, 'member');
  const first = await token(page);
  const group = await call('chats', { chatType: 'SELF' }, first);
  const path = origin + '/#/chat/' + group.id;
  await page.goto(path);
  const input = page.getByPlaceholder('Type a message');
  await input.fill(draft);
  await waitFor(() => subscriptions === 1, 8);
  await sleep(4000);
  await edit(page, 'renamed');
  await waitFor(() => subscriptions === 2, 8);
  const second = await token(page);
  assert.equal(claims(first).id, claims(second).id);
  await sleep(Math.max(0, claims(first).exp * 1000 - Date.now() + 200));
  assert.equal(page.url(), path);
  assert.equal(await input.inputValue(), draft);
  await input.press('Enter');
  await page.getByText(draft, { exact: true }).waitFor();
  assert.equal(sent, 1);
  assert.equal(subscriptions, 2);
  const history = await call('messages/chat/' + group.id + '/all', undefined, second);
  assert.equal(history.length, 1);
  assert.equal(history[0].senderId, claims(second).id);
  console.log('PASS profile PUT, draft, old token expiry, single SEND and delivery');

  await context.setOffline(true);
  await page.waitForFunction(() => !navigator.onLine);
  await input.fill('not sent offline');
  await input.press('Enter');
  assert.equal(await input.inputValue(), 'not sent offline');
  await context.setOffline(false);
  await page.waitForFunction(() => navigator.onLine);
  assert.equal(await input.inputValue(), 'not sent offline');
  assert.equal(sent, 1);
  console.log('PASS offline draft and no automatic resend');

  for (const change of ['logout', 'other', 'same']) {
    const session = await call('auth/access_token', { username: 'renamed', password });
    await page.evaluate(pair => {
      localStorage.setItem('refreshToken', pair.refreshToken);
      localStorage.setItem('accessToken', pair.accessToken);
    }, session);
    await page.goto(path);
    await page.reload();
    await page.locator('.profile-wrapper').waitFor();
    const tab = await context.newPage();
    await tab.goto(origin);
    await tab.locator('.profile-wrapper').waitFor();
    const received = Promise.withResolvers();
    const release = Promise.withResolvers();
    await page.route(api + '/api/users', async route => {
      if (route.request().method() !== 'PUT') return route.continue();
      const response = await route.fetch();
      assert.equal(response.status(), 200);
      received.resolve();
      await release.promise;
      await route.fulfill({ response }).catch(() => {});
    }, { times: 1 });
    await edit(page, 'renamed');
    await Promise.race([received.promise, sleep(6000).then(() => { throw new Error('Missing PUT'); })]);
    await tab.locator('[aria-label="Выйти"]').click();
    await tab.locator('mat-dialog-actions').getByText('Выйти', { exact: true }).click();
    await tab.locator('input[name=username]:visible').waitFor();
    if (change !== 'logout') await login(tab, change === 'other' ? 'other' : 'renamed');
    const active = await token(tab);
    release.resolve();
    await sleep(500);
    assert.ok(await token(tab) === active && await token(page) === active);
    await tab.close();
    console.log('PASS delayed PUT after ' + change);
  }
} finally {
  web?.close();
  await chrome?.close();
  await cleanup();
}
