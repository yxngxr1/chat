import { execFileSync } from 'node:child_process';
import { firefox } from 'playwright';
import { cpSync, readFileSync } from 'node:fs';
import { createHash, createPublicKey, randomBytes, verify } from 'node:crypto';
import assert from 'node:assert/strict';

const dir = process.argv[2];
const adminPassword = readFileSync(0, 'utf8').trim();
const config = JSON.parse(readFileSync(dir + '/external.json'));
const keys = JSON.parse(readFileSync(dir + '/internal-keys.json')).keys;
const redirect = 'http://localhost:8081/';
const auth = new URL(config.issuer).origin;
const client = 'chat-web';
const random = () => randomBytes(32).toString('base64url');
const username = 'smoke' + randomBytes(6).toString('hex');
const newName = username + 'new';
const password = random();
const updated = random();
const contexts = [];
let step = 'launch';

async function openBrowser(name) {
  const profile = dir + '/' + name;
  cpSync(dir + '/firefox', profile, { recursive: true });
  const context = await firefox.launchPersistentContext(profile, { headless: true, locale: 'en-US' });
  contexts.push(context);
  const page = await context.newPage();
  page.setDefaultTimeout(15000);
  if (process.argv[3] === '--web') return page;
  // Intercept only the SPA callback. Requests to the issuer use the real browser and CORS.
  await page.addInitScript(callback => {
    if (location.origin + location.pathname === callback) {
      // Firefox follows 302s without a second Playwright route event. Stop the Angular hash router.
      window.stop();
      window.oidcResult = location.hash.slice(1);
      history.replaceState(null, '', '/');
    }
  }, redirect);
  return page;
}

function request(overrides = {}) {
  const verifier = random();
  const state = random();
  const url = new URL(config.authorization_endpoint);
  url.search = new URLSearchParams({
    response_type: 'code', response_mode: 'fragment', client_id: client,
    redirect_uri: redirect, scope: 'openid', state,
    code_challenge_method: 'S256',
    code_challenge: createHash('sha256').update(verifier).digest('base64url'),
    ...overrides
  });
  return { url, state, verifier };
}

async function token(page, form, expectError) {
  const result = await page.evaluate(async ({ endpoint, body }) => {
    const response = await fetch(endpoint, { method: 'POST', body: new URLSearchParams(body) });
    return { status: response.status, json: await response.json() };
  }, { endpoint: config.token_endpoint, body: { client_id: client, ...form } });
  if (expectError) {
    assert.equal(result.status, 400);
    assert.equal(result.json.error, 'invalid_grant');
    return;
  }
  assert.equal(result.status, 200);
  const { access_token: jwt, refresh_token: refresh } = result.json;
  assert.ok(refresh);
  const [header, payload, signature] = jwt.split('.');
  const decode = part => JSON.parse(Buffer.from(part, 'base64url'));
  const { alg, kid } = decode(header);
  assert.equal(alg, 'RS256');
  const jwk = keys.find(k => k.kid === kid && k.use === 'sig');
  assert.ok(jwk);
  assert.ok(verify('RSA-SHA256', Buffer.from(header + '.' + payload),
    createPublicKey({ format: 'jwk', key: jwk }), Buffer.from(signature, 'base64url')));
  const claims = decode(payload);
  assert.equal(claims.iss, config.issuer);
  assert.equal(claims.azp, client);
  assert.ok(claims.sid && claims.sub && claims.exp > Date.now() / 1000);
  assert.ok(Array.isArray(claims.aud));
  assert.ok(['chat-api', 'delivery-api'].every(consumer => claims.aud.includes(consumer)));
  assert.ok(claims.realm_access.roles.includes('chat-user'));
  return { ...claims, refresh, jwt };
}

async function exchange(page, flow, badVerifier = false) {
  await page.waitForFunction(() => window.oidcResult);
  const params = new URLSearchParams(await page.evaluate(() => window.oidcResult));
  assert.ok(params.get('state') === flow.state && params.has('code'));
  await page.evaluate(() => delete window.oidcResult);
  return token(page, {
    grant_type: 'authorization_code', redirect_uri: redirect,
    code: params.get('code'), code_verifier: badVerifier ? random() : flow.verifier
  }, badVerifier);
}

function renew(page, current, revoked = false) {
  return token(page, { grant_type: 'refresh_token', refresh_token: current.refresh }, revoked);
}

async function login(page, name, secret) {
  await page.locator('#username').fill(name);
  await page.locator('#password').fill(secret);
  await page.locator('#kc-login').click();
}

async function submitRegistration(page, name) {
  for (const [field, value] of Object.entries({
    username: name, firstName: 'Local', lastName: 'Smoke', email: name + '@example.test',
    password, 'password-confirm': password
  })) await page.locator('#' + field).fill(value);
  await page.locator('[type=submit]').last().click();
}

async function register(page, name) {
  step = 'registration';
  const flow = request();
  await page.goto(flow.url.href);
  await page.getByRole('link', { name: 'Register' }).click();
  await submitRegistration(page, name);
  const first = await exchange(page, flow);
  assert.ok(!first.realm_access.roles.includes('chat-admin'));
  if (process.argv[3] === '--delivery') return first;
  step = 'edit profile';
  const profile = request({ kc_action: 'UPDATE_PROFILE' });
  await page.goto(profile.url.href);
  await page.locator('#firstName').fill('Updated');
  await page.locator('#username').fill(newName);
  await page.locator('#email').fill(newName + '@example.test');
  await page.locator('[type=submit]').first().click();
  const edited = await exchange(page, profile);
  assert.equal(edited.given_name, 'Updated');
  assert.equal(edited.preferred_username, newName);
  assert.equal(edited.email, newName + '@example.test');
  step = 'change password';
  const change = request({ kc_action: 'UPDATE_PASSWORD' });
  await page.goto(change.url.href);
  if (await page.locator('#password').isVisible()) {
    await page.locator('#password').fill(password);
    await page.locator('#kc-login').click();
  }
  await page.locator('#password-new').fill(updated);
  await page.locator('#password-confirm').fill(updated);
  await page.locator('[type=submit]').first().click();
  const current = await exchange(page, change);
  assert.equal(current.sub, first.sub);
  return current;
}

async function run() {
  const a = await openBrowser('first');
  if (process.argv[3] === '--web') {
    const { checkWeb } = await import('./web.mjs');
    await checkWeb(a, await openBrowser('other'), {
      username, submitRegistration, config,
      signIn: page => login(page, username, password),
      step: label => step = label
    });
    return;
  }
  let first = await register(a, username);
  if (process.argv[3] === '--delivery') {
    const other = await register(await openBrowser('other'), newName);
    step = 'Delivery WSS';
    const { checkDelivery } = await import('../gateway-test/delivery.mjs');
    await checkDelivery(dir, first, other);
    return;
  }
  console.log('PASS registration, profile, password, JWT signature and claims');
  step = 'second login';
  const b = await openBrowser('second');
  const flow = request();
  await b.goto(flow.url.href);
  await login(b, newName, updated);
  let second = await exchange(b, flow);
  assert.equal(first.sub, second.sub);
  assert.equal(second.given_name, 'Updated');
  assert.notEqual(first.sid, second.sid);
  first = await renew(a, first);
  second = await renew(b, second);
  console.log('PASS two distinct sessions and refresh');
  step = 'account console';
  const account = await a.context().newPage();
  await account.goto(config.issuer + '/account/account-security/device-activity');
  await account.getByText('Current session', { exact: true }).waitFor();
  assert.equal(await account.getByText('IP address', { exact: true }).count(), 2);

  step = 'admin console';
  const admin = await openBrowser('admin');
  const adminRoot = auth + '/admin/master/console/';
  await admin.goto(adminRoot);
  const signedIn = admin.waitForResponse(r =>
    r.url() === auth + '/realms/master/protocol/openid-connect/token' && r.status() === 200);
  await login(admin, 'bootstrap', adminPassword);
  const adminJwt = (await (await signedIn).json()).access_token;
  await admin.waitForURL(adminRoot + '**');
  await admin.goto(adminRoot + '#/vtelegramme/users/' + first.sub + '/sessions');
  const row = admin.getByRole('row').filter({ hasText: 'account-console' }).filter({ hasText: 'chat-web' });
  await row.waitFor();
  step = 'role mapping';
  // Use only the freshly created test user's id and this test admin's in-memory session.
  async function setRole(method) {
    return admin.evaluate(async ({ method, jwt, user }) => {
      const base = '/admin/realms/vtelegramme';
      const headers = { Authorization: 'Bearer ' + jwt, 'Content-Type': 'application/json' };
      const role = await fetch(base + '/roles/chat-admin', { headers }).then(r => r.json());
      const res = await fetch(base + '/users/' + user + '/role-mappings/realm', {
        headers, method, body: JSON.stringify([role])
      });
      return res.status;
    }, { method, jwt: adminJwt, user: first.sub });
  }
  assert.equal(await setRole('POST'), 204);
  try {
    second = await renew(b, second);
    assert.ok(second.realm_access.roles.includes('chat-admin'));
  } finally {
    assert.equal(await setRole('DELETE'), 204);
  }
  second = await renew(b, second);
  assert.ok(!second.realm_access.roles.includes('chat-admin'));
  console.log('PASS Account Console, role assignment and removal');

  step = 'admin revocation';
  const sessionUrl = auth + '/admin/realms/vtelegramme/sessions/' + first.sid;
  await admin.route('**/sessions/**', route => {
    const req = route.request();
    if (req.method() === 'DELETE' && req.url().split('?')[0] !== sessionUrl) return route.abort();
    return route.continue();
  });
  await row.getByRole('button', { name: 'Kebab toggle' }).click();
  const removed = admin.waitForResponse(r =>
    r.request().method() === 'DELETE' && r.url().split('?')[0] === sessionUrl);
  await admin.getByText('Sign out', { exact: true }).click();
  assert.equal((await removed).status(), 204);
  await renew(a, first, true);
  const remaining = await renew(b, second);
  assert.equal(remaining.sid, second.sid);
  console.log('PASS selected session: invalid_grant, other session: refresh OK');

  step = 'PKCE and redirect restrictions';
  const missing = request();
  missing.url.searchParams.delete('code_challenge');
  missing.url.searchParams.delete('code_challenge_method');
  const plain = request({ code_challenge_method: 'plain' });
  const foreign = request({ redirect_uri: 'http://localhost:8081/other' });
  for (const test of [missing, plain, foreign]) {
    const response = await b.goto(test.url.href, { waitUntil: 'commit' });
    if (new URL(b.url()).origin === auth) {
      assert.equal(response.status(), 400);
    } else {
      assert.ok(test !== foreign);
      await b.waitForFunction(() => window.oidcResult);
      const params = new URLSearchParams(await b.evaluate(() => window.oidcResult));
      assert.equal(params.get('error'), 'invalid_request');
      assert.ok(!params.has('code'));
    }
  }
  const bad = request();
  await b.goto(bad.url.href, { waitUntil: 'commit' });
  await exchange(b, bad, true);
  console.log('PASS missing PKCE, plain, foreign redirect and wrong verifier rejected');

  if (process.argv[3] === '--restart') {
    step = 'persistence';
    execFileSync('bash', ['deploy/auth-test/restart.sh'], { stdio: 'inherit' });
    await a.context().clearCookies();
    const again = request();
    await a.goto(again.url.href);
    await login(a, newName, updated);
    const restored = await exchange(a, again);
    assert.equal(restored.sub, first.sub);
    assert.equal(restored.given_name, 'Updated');
    console.log('PASS same user and signing key after restart');
  }
}

try {
  await run();
} catch (error) {
  // Playwright diagnostics can contain authorization URLs. Report only the failing step and line.
  const source = error.stack?.match(/(?:sessions|web)[.]mjs:[0-9]+/)?.[0];
  console.error('FAIL', step, error.name, source);
  process.exitCode = 1;
} finally {
  for (const ctx of contexts) await ctx.close();
}
