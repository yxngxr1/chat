// Provision the disabled import or an existing realm. Do not pass credentials on the command line.
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const spec = JSON.parse(readFileSync(new URL('./chart/vtelegramme-realm.json', import.meta.url)));
const template = spec.clients.find(client => client.clientId === 'chat-deletion');

export async function provision(server, adminToken, secret) {
  const url = new URL(server);
  if (url.protocol !== 'https:' && !(url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname))) {
    throw new Error('Use HTTPS or a loopback port forward');
  }
  if (!adminToken || !secret || secret.length < 32) throw new Error('Missing admin token or service secret');
  const root = url.origin + '/admin/realms/vtelegramme';
  async function api(path, method = 'GET', body) {
    const response = await fetch(root + path, {
      method, redirect: 'error', signal: AbortSignal.timeout(10000),
      headers: { Authorization: 'Bearer ' + adminToken, 'Content-Type': 'application/json' },
      body: body && JSON.stringify(body)
    });
    if (!response.ok) throw new Error('Keycloak configuration failed, HTTP ' + response.status);
    if (method === 'GET') return response.json();
  }
  const lookup = async name => (await api('/clients?clientId=' + name)).find(c => c.clientId === name);
  let client = await lookup(template.clientId);
  if (!client) {
    await api('/clients', 'POST', template);
    client = await lookup(template.clientId);
  }
  if (client.publicClient || !client.serviceAccountsEnabled || client.standardFlowEnabled ||
      client.directAccessGrantsEnabled || client.implicitFlowEnabled || client.fullScopeAllowed) {
    throw new Error('Existing client is not a dedicated service account');
  }
  const path = '/clients/' + client.id;
  const adminScope = (await api('/client-scopes')).find(s => s.name === 'kc-admin-api');
  if (!adminScope) throw new Error('Keycloak 26.8.2 kc-admin-api scope is required');
  if (!(await api(path + '/optional-client-scopes')).some(scope => scope.id === adminScope.id)) {
    await api(path + '/optional-client-scopes/' + adminScope.id, 'PUT');
  }
  const account = await api(path + '/service-account-user');
  const manager = await lookup('realm-management');
  const role = await api('/clients/' + manager.id + '/roles/manage-users');
  for (const prefix of [path + '/scope-mappings', '/users/' + account.id + '/role-mappings']) {
    const mappings = await api(prefix);
    const unexpected = (mappings.realmMappings || []).some(r => r.name !== 'default-roles-vtelegramme') ||
      Object.values(mappings.clientMappings || {}).some(group =>
        group.id !== manager.id || group.mappings.some(r => r.id !== role.id));
    if (unexpected) throw new Error('Unexpected permissions on deletion client');
    const target = prefix + '/clients/' + manager.id;
    if (!(await api(target)).some(r => r.id === role.id)) await api(target, 'POST', [role]);
  }
  const configured = await api(path + '/client-secret');
  if (!client.enabled || configured.value !== secret) {
    await api(path, 'PUT', { ...template, secret, enabled: true });
  }
  if ((await api(path + '/client-secret')).value !== secret) throw new Error('Service secret was not applied');
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await provision(process.env.KEYCLOAK_URL, process.env.KEYCLOAK_ADMIN_TOKEN, process.env.CHAT_KEYCLOAK_CLIENT_SECRET);
  console.log('Configured chat-deletion in vtelegramme');
}
