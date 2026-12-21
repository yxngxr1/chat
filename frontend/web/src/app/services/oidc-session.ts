import Keycloak from 'keycloak-js';
import { BehaviorSubject } from 'rxjs';

// Each successful authorization returns to a new document with its own adapter.
export class OidcSession {
  readonly tokens: BehaviorSubject<string | null>;
  private timer?: ReturnType<typeof setTimeout>;

  static async initializeClient(issuer: string): Promise<Keycloak> {
    const url = new URL(issuer);
    const realm = /^\/realms\/([^/]+)$/.exec(url.pathname)?.[1];
    if (url.protocol !== 'https:' || !realm) throw new Error('Invalid Keycloak issuer');
    const client = new Keycloak({ url: url.origin, realm, clientId: 'chat-web' });
    const chat = /^#\/chat\/\d+$/.test(location.hash) ? location.hash : '';
    await client.init({
      onLoad: 'check-sso', checkLoginIframe: false,
      flow: 'standard', pkceMethod: 'S256', responseMode: 'fragment',
      redirectUri: location.origin + '/' + chat, logoutMethod: 'POST'
    });
    return client;
  }

  constructor(private readonly client: Keycloak) {
    this.tokens = new BehaviorSubject(client.token ?? null);
    if (client.token) this.scheduleRefresh();
  }

  login(): Promise<void> {
    return this.client.login({ redirectUri: location.origin + '/' });
  }

  register(): Promise<void> {
    return this.client.register({ redirectUri: location.origin + '/' });
  }

  accountUrl(): string {
    return this.client.createAccountUrl({ redirectUri: location.origin + '/' });
  }

  valid(): boolean {
    return !!this.client.token && !this.client.isTokenExpired(0);
  }

  private scheduleRefresh(): void {
    clearTimeout(this.timer);
    const { exp, iat } = this.client.tokenParsed ?? {};
    if (!exp || !iat || exp <= iat) throw new Error('Missing token lifetime');
    const lifetime = exp - iat;
    const lead = Math.min(30, lifetime / 2);
    const delay = (exp + (this.client.timeSkew ?? 0) - lead) * 1000 - Date.now();
    this.timer = setTimeout(() => void this.accessToken(-1), Math.max(1000, delay));
  }

  async accessToken(minValidity = 5): Promise<string | null> {
    if (!this.tokens.value) return null;
    try {
      // The adapter shares one refresh request between concurrent callers.
      await this.client.updateToken(minValidity);
      if (!this.tokens.value) {
        await this.client.clearToken();
        return null;
      }
      if (!this.client.token) {
        await this.end();
        return null;
      }
      if (this.client.token !== this.tokens.value) {
        this.scheduleRefresh();
        this.tokens.next(this.client.token);
      }
      return this.tokens.value;
    } catch {
      await this.end();
      return null;
    }
  }

  async end(signOut = false): Promise<void> {
    if (!this.tokens.value) return;
    clearTimeout(this.timer);
    this.tokens.next(null);
    try {
      // POST needs the ID token for its hidden form field until the form is submitted.
      if (signOut) await this.client.logout({ redirectUri: location.origin + '/' });
    } finally {
      await this.client.clearToken();
    }
  }
}
