import assert from 'node:assert/strict';

const origin = 'https://chat.localhost:8443';
const eventsUrl = 'wss://chat.localhost:8443/ws/events';
const button = (page, name) => page.getByRole('button', { name, exact: true });
const login = page => button(page, 'Войти через Keycloak').waitFor();
const api = (page, path, method = 'GET') => page.waitForResponse(r =>
  r.url() === origin + '/api/' + path && r.request().method() === method && r.status() === 200);

async function subscription(page) {
  const socket = await page.waitForEvent('websocket', ws => ws.url() === eventsUrl);
  const [sent, received] = await Promise.all([
    socket.waitForEvent('framesent'), socket.waitForEvent('framereceived')
  ]);
  const auth = JSON.parse(sent.payload);
  assert.ok(auth.type === 'auth' && auth.protocol === 1 && auth.token);
  assert.deepEqual(JSON.parse(received.payload), {type: 'ready', protocol: 1});
  return socket;
}

async function createDialog(page, name) {
  await button(page, 'Начать диалог').click();
  // Let the initial ten suggestions load before filtering on a reused cluster.
  await page.locator('.user-item').first().waitFor();
  await page.getByPlaceholder('Поиск по нику').fill(name);
  await page.locator('.user-item').getByText(name, { exact: true }).click();
  const [created] = await Promise.all([api(page, 'chats', 'POST'), button(page, 'Создать').click()]);
  return created.json();
}

export async function checkWeb(a, b, { username, submitRegistration, signIn, config, step }) {
  let unsafe = false;
  let recipient, hold;
  await b.routeWebSocket(eventsUrl, async route => {
    if (hold) await hold.promise;
    recipient = route.connectToServer();
  });
  const tokenUrl = /[?#&](?:access_token|refresh_token|id_token|id_token_hint|token)=/i;
  async function enter(page, name) {
    step('Angular login');
    let current;
    page.on('websocket', socket => {
      if (socket.url() !== eventsUrl || (current && !current.isClosed())) unsafe = true;
      current = socket;
      // Only the initial auth frame is allowed on the client side.
      let sent = false;
      socket.on('framesent', () => {
        if (sent) unsafe = true;
        sent = true;
      });
    });
    page.on('framenavigated', frame => { if (tokenUrl.test(frame.url())) unsafe = true; });
    page.on('request', request => {
      if (tokenUrl.test(request.url()) || request.url().startsWith(origin + '/ws/') ||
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
    const chat = await createDialog(page, name);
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
  console.log('PASS Angular HTTPS, two profiles, SELF, token refresh and WSS rotation');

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
  let [me, chats, active] = await Promise.all([api(a, 'users/me'), api(a, 'chats'), subscription(a), signIn(a)]);
  assert.equal((await me.json()).id, first.user.id);
  assert.deepEqual((await chats.json()).map(item => item.id), [first.chat.id]);
  assert.equal(await a.locator('.chat-name').innerText(), first.chat.name);
  assert.ok(!unsafe);
  console.log('PASS logout POST, socket closed, protected route, invalid_grant, other session active, password login, no tokens in URLs');

  step('PRIVATE via Angular');
  const chat = await createDialog(a, other.user.username);
  assert.equal(chat.type, 'PRIVATE');
  const path = 'messages/chat/' + chat.id;
  const url = origin + '/api/' + path;
  const latest = page => page.waitForResponse(r => r.url().split('?')[0] === url &&
    !new URL(r.url()).searchParams.has('localDateTime') && r.request().method() === 'GET' && r.ok());
  for (const page of [a, b]) {
    const [initial] = await Promise.all([latest(page), page.goto(origin + '/#/chat/' + chat.id)]);
    assert.deepEqual(await initial.json(), []);
  }
  let posts = 0;
  a.on('request', r => { if (r.url() === url && r.method() === 'POST') posts++; });
  const created = socket => socket.waitForEvent('framereceived', frame => {
    const event = JSON.parse(frame.payload);
    return event.type === 'message.created' && event.chatId === chat.id;
  });
  const input = a.getByPlaceholder('Type a message');
  async function send(content) {
    await input.fill(content);
    const [post, event] = await Promise.all([api(a, path, 'POST'), created(active), input.press('Enter')]);
    assert.deepEqual(post.request().postDataJSON(), {content});
    const saved = await post.json();
    assert.equal(saved.senderId, first.user.id);
    assert.equal(saved.id, JSON.parse(event.payload).messageId);
    assert.equal(await input.inputValue(), '');
    return saved;
  }
  async function rows(page, messages) {
    await page.getByText(messages[0].content, {exact: true}).waitFor();
    assert.deepEqual(await page.locator('.message-text').allTextContents(), messages.map(m => m.content));
  }

  step('background recipient tab');
  // Playwright's Firefox forces every page active (docShell.forceActiveState/overrideHasFocus).
  // Emulate the browser lifecycle; HTTP, layout, IntersectionObserver and WSS remain real.
  await b.evaluate(() => {
    Object.defineProperty(document, 'visibilityState', {configurable: true, get: () => 'hidden'});
    Object.defineProperty(document, 'hasFocus', {configurable: true, value: () => false});
    document.dispatchEvent(new Event('visibilitychange'));
  });
  assert.equal(await b.evaluate(() => document.visibilityState), 'hidden');
  let readCommands = 0;
  b.on('request', r => { if (r.url() === url + '/read' && r.method() === 'PUT') readCommands++; });
  step('single POST, notification and history in both browsers');
  const [notification, loaded, sent] = await Promise.all([
    created(other.socket), latest(b), send('first ' + username)
  ]);
  const event = JSON.parse(notification.payload);
  assert.equal(event.messageId, sent.id);
  assert.ok(!('content' in event));
  assert.deepEqual(await loaded.json(), [sent]);
  await Promise.all([rows(a, [sent]), rows(b, [sent])]);
  // The recipient only had SELF in the sidebar before the first notification.
  await b.locator('.chat-name').nth(1).waitFor();
  assert.equal(await b.locator('.chat-name').count(), 2);
  assert.equal(posts, 1);
  assert.ok(!unsafe);
  console.log('PASS PRIVATE', chat.id, 'single POST', sent.id, 'WSS without text, one row per browser, no STOMP');

  step('background tab keeps the message unread');
  const savedReceipts = await b.evaluate(async ({path, token}) => {
    const response = await fetch('/api/' + path + '/receipts', {headers: {Authorization: 'Bearer ' + token}});
    if (!response.ok) throw new Error('Receipts failed');
    return response.json();
  }, {path, token: other.tokens.access_token});
  assert.equal(savedReceipts.readPosition, 0);
  assert.equal(readCommands, 0);
  await a.getByText('Отправлено', {exact: true}).waitFor();
  step('viewing the incoming message persists read and notifies the sender');
  const [read, receipt] = await Promise.all([
    b.waitForResponse(r => r.url() === url + '/read' && r.request().method() === 'PUT' && r.status() === 204),
    api(a, path + '/receipts'), b.evaluate(() => {
      delete document.visibilityState;
      delete document.hasFocus;
      document.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('focus'));
    })
  ]);
  assert.deepEqual(read.request().postDataJSON(), {messageId: sent.id});
  assert.ok((await receipt.json()).participants.some(p => p.userId === other.user.id && p.readPosition >= sent.createdPosition));
  await a.getByText('Прочитано', {exact: true}).waitFor();
  assert.equal(readCommands, 1);
  step('sender reload restores the read label from receipts');
  const [reconnected, restored] = await Promise.all([
    subscription(a), api(a, path + '/receipts'), a.reload({waitUntil: 'commit'})
  ]);
  active = reconnected;
  assert.ok((await restored.json()).participants.some(p => p.userId === other.user.id && p.readPosition >= sent.createdPosition));
  await a.getByText('Прочитано', {exact: true}).waitFor();
  console.log('PASS READ-02 simulated background: no PUT, viewing: read 204 and sender label, reload: persisted receipt');

  step('miss a publication with recipient WSS disconnected');
  hold = Promise.withResolvers();
  await Promise.all([other.socket.waitForEvent('close'), recipient.close()]);
  const missed = await send('missed ' + username);
  await rows(a, [missed, sent]);
  await rows(b, [sent]);
  step('recover current dialog on ready');
  const recovered = Promise.all([subscription(b), latest(b)]);
  hold.resolve();
  const [, snapshot] = await recovered;
  assert.deepEqual(await snapshot.json(), [missed, sent]);
  await rows(b, [missed, sent]);
  assert.equal(posts, 2);
  assert.ok(!unsafe);
  console.log('PASS WSS reconnect, ready and GET restored', missed.id, 'without reload or duplicate');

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
