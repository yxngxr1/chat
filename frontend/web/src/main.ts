import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { AppComponent } from './app/app.component';
import { environment } from './environment';
import { OidcSession } from './app/services/oidc-session';

async function start() {
  const config = environment.oidc;
  if (config) {
    if (location.origin !== config.origin) {
      location.replace(config.origin + '/');
      return;
    }
    if (location.protocol !== 'https:' || environment.apiUrl !== location.origin) {
      throw new Error('Invalid OIDC origin');
    }
    // Keycloak consumes the callback fragment before the hash router sees it.
    const client = await OidcSession.initializeClient(config.issuer);
    appConfig.providers.push({ provide: OidcSession, useFactory: () => new OidcSession(client) });
  }
  await bootstrapApplication(AppComponent, appConfig);
}

start().catch(() => {
  const retry = document.createElement('a');
  retry.href = '/';
  retry.textContent = 'Не удалось открыть приложение. Повторить';
  document.querySelector('app-root')?.replaceChildren(retry);
});
