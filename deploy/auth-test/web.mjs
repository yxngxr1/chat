import assert from 'node:assert/strict';

const origin = 'https://chat.localhost:8443';
const button = (page, name) => page.getByRole('button', { name, exact: true });
const login = page => button(page, 'Войти через Keycloak').waitFor();
const api = (page, path, method = 'GET') => page.waitForResponse(r =>
  r.url() === origin + '/api/' + path && r.request().method() === method && r.status() === 200);

async function subscription(page) {
  const socket = await page.waitForEvent('websocket', ws => ws.url().startsWith('wss://chat.localhost:8443/ws/'));
  await socket.waitForEvent('framesent', frame => frame.payload.includes('SUBSCRIBE'));
  return socket;
}

export async function checkWeb(a, b, { username, submitRegistration, signIn, config, step }) {
  let unsafe = false;
  const tokenUrl = /[?#&](?:access_token|refresh_token|id_token|id_token_hint|token)=/i;
  async function enter(page, name) {
    step('Angular login');
    page.on('framenavigated', frame => { if (tokenUrl.test(frame.url())) unsafe = true; });
    page.on('request', request => {
      if (tokenUrl.test(request.url()) ||
          (request.headers().authorization && !request.url().startsWith(origin + '/api/'))) unsafe = true;
    });
    await page.clock.install();
    await page.goto('http://localhost:8081/', { waitUntil: 'commit' });
    await login(page);
    assert.equal(new URL(page.url()).origin, origin);
    await button(page, 'Создать аккаунт').click();
    step('Angular registration and /me');
    const [me, , socket, exchange] = await Promise.all([
      api(page, 'users/me'), api(page, 'chats'), subscription(page),
      page.waitForResponse(r => r.url() === config.token_endpoint && r.status() === 200),
      submitRegistration(page, name)
    ]);
    const user = await me.json();
    assert.equal(user.username, name);
    assert.ok(Number.isSafeInteger(user.id));
    const tokens = await exchange.json();
    assert.ok(me.request().headers().authorization === 'Bearer ' + tokens.access_token);
    assert.equal(await page.locator('.profile-label').innerText(), name);
    await page.locator('.profile-wrapper button').click();
    const account = page.getByRole('link', { name: 'Изменить в Keycloak' });
    assert.ok((await account.getAttribute('href')).startsWith(config.issuer + '/account?'));
    await button(page, 'Закрыть').click();
    step('SELF via Angular');
    await button(page, 'Начать диалог').click();
    // Let the initial ten suggestions load before filtering on a reused cluster.
    await page.locator('.user-item').first().waitFor();
    await page.getByPlaceholder('Поиск по нику').fill(name);
    await page.locator('.user-item').getByText(name, { exact: true }).click();
    const [created] = await Promise.all([api(page, 'chats', 'POST'), button(page, 'Создать').click()]);
    const chat = await created.json();
    assert.equal(chat.type, 'SELF');
    await page.locator('.chat-name', { hasText: name }).waitFor();
    return { page, user, chat, socket, tokens };
  }

  async function refresh(session) {
    const { page, user, chat, socket, tokens } = session;
    step('Angular refresh and socket rotation');
    const { iat, exp } = JSON.parse(Buffer.from(tokens.access_token.split('.')[1], 'base64url'));
    // Advance only the browser timer. The real Keycloak instance must accept the refresh.
    const [response, next] = await Promise.all([
      page.waitForResponse(r => r.url() === config.token_endpoint &&
        r.request().postData()?.includes('grant_type=refresh_token') && r.status() === 200),
      subscription(page), page.clock.fastForward((exp - iat - 1) * 1000)
    ]);
    assert.ok(socket.isClosed());
    session.socket = next;
    session.tokens = await response.json();
    const jwt = session.tokens.access_token;
    assert.ok(jwt && tokens.access_token !== jwt);
    step('Angular profile and own chat after refresh');
    const [opened] = await Promise.all([api(page, 'chats/' + chat.id), page.locator('.chat-name').click()]);
    assert.ok(opened.request().headers().authorization === 'Bearer ' + jwt);
    const [profile, chats] = await page.evaluate(async token => {
      const get = path => fetch('/api/' + path, { headers: { Authorization: 'Bearer ' + token } }).then(r => r.json());
      return Promise.all([get('users/me'), get('chats')]);
    }, jwt);
    assert.equal(profile.id, user.id);
    assert.deepEqual(chats.map(item => item.id), [chat.id]);
    assert.ok(await page.evaluate(() => [localStorage, sessionStorage].every(store =>
      Object.values(store).every(value => !/eyJ[\w-]+\.[\w-]+\.[\w-]+/.test(value)))));
  }

  const first = await enter(a, username);
  const other = await enter(b, username + 'new');
  assert.notEqual(first.user.id, other.user.id);
  assert.notEqual(first.chat.id, other.chat.id);
  await refresh(first);
  console.log('PASS Angular HTTPS, two profiles, SELF, token refresh and STOMP rotation');

  step('Angular logout');
  await button(a, 'Выйти').click();
  await Promise.all([
    a.waitForRequest(r => r.url() === config.end_session_endpoint && r.method() === 'POST'),
    first.socket.waitForEvent('close'),
    a.getByRole('dialog').getByRole('button', { name: 'Выйти' }).click()
  ]);
  await login(a);
  step('protected route and rejected refresh');
  await a.goto(origin + '/#/chat/' + first.chat.id);
  await a.reload({ waitUntil: 'commit' });
  await login(a);
  assert.equal(await a.locator('app-chat-page, .profile-wrapper').count(), 0);
  const denied = await a.evaluate(async ({ endpoint, refresh }) => {
    const response = await fetch(endpoint, { method: 'POST', body: new URLSearchParams({
      client_id: 'chat-web', grant_type: 'refresh_token', refresh_token: refresh
    }) });
    return [response.status, (await response.json()).error];
  }, { endpoint: config.token_endpoint, refresh: first.tokens.refresh_token });
  assert.deepEqual(denied, [400, 'invalid_grant']);
  await refresh(other);
  step('Angular password login');
  await button(a, 'Войти через Keycloak').click();
  const [me, chats, active] = await Promise.all([api(a, 'users/me'), api(a, 'chats'), subscription(a), signIn(a)]);
  assert.equal((await me.json()).id, first.user.id);
  assert.deepEqual((await chats.json()).map(item => item.id), [first.chat.id]);
  assert.equal(await a.locator('.chat-name').innerText(), first.chat.name);
  assert.ok(!unsafe);
  console.log('PASS logout POST, socket closed, protected route, invalid_grant, other session active, password login, no tokens in URLs');

  step('expired session with open profile');
  await a.locator('.profile-wrapper button').click();
  await a.getByRole('dialog').waitFor();
  await a.route(config.token_endpoint, route => route.fulfill({
    status: 400, json: { error: 'invalid_grant' }, headers: { 'Access-Control-Allow-Origin': origin }
  }), { times: 1 });
  await Promise.all([
    a.waitForResponse(r => r.url() === config.token_endpoint && r.status() === 400),
    active.waitForEvent('close'), a.clock.fastForward('06:00')
  ]);
  step('login route after refresh rejection');
  await a.locator('app-login').waitFor({ state: 'attached' });
  step('dismiss profile after refresh rejection');
  await a.locator('mat-dialog-container').waitFor({ state: 'detached' });
  await login(a);
  assert.equal(await a.locator('app-chat-page, .profile-wrapper').count(), 0);
  console.log('PASS simulated refresh rejection clears profile, dialog and socket');
}
