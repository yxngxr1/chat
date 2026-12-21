import assert from 'node:assert/strict';
import { once } from 'node:events';
import { readFileSync } from 'node:fs';
import { request } from 'node:https';

export const origin = 'https://chat.localhost:8443';
export const auth = 'https://auth.localhost:8443';

export function gateway(directory, withKeycloak = false) {
  // Resolve only the local test hosts. Keep hostname verification and SNI enabled.
  const tls = {
    family: 4,
    lookup: (_name, _options, callback) => callback(null, '127.0.0.1', 4),
    ca: readFileSync(directory + '/chat.crt'),
  };
  const keycloak = withKeycloak ? { ...tls, ca: readFileSync(directory + '/auth.crt') } : undefined;

  async function http(path, status, { base = origin, token, body, method = body ? 'POST' : 'GET', headers = {} } = {}) {
    const options = base === auth ? keycloak : tls;
    const req = request(base + path, {
      ...options,
      method,
      headers: {
        ...headers,
        ...(token && { Authorization: 'Bearer ' + token }),
        ...(body && { 'Content-Type': 'application/json' }),
      },
      signal: AbortSignal.timeout(10000),
    });
    const result = once(req, 'response');
    req.end(body && JSON.stringify(body));
    const [response] = await result;
    assert.equal(response.statusCode, status, base + path + ' returned ' + response.statusCode);
    let text = '';
    response.setEncoding('utf8');
    for await (const chunk of response) text += chunk;
    console.log(status, base + path);
    return { text, headers: response.headers };
  }

  return { tls, keycloak, http };
}
