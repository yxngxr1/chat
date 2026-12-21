import { HttpClient, HttpHeaders } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, flushMicrotasks, TestBed } from '@angular/core/testing';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router } from '@angular/router';
import Keycloak from 'keycloak-js';
import { appConfig } from '../app.config';
import { AuthGuard } from '../guard/auth.guard';
import { AuthService } from './auth.service';
import { OidcSession } from './oidc-session';

describe('Keycloak session', () => {
  let client: jasmine.SpyObj<Keycloak>;
  let session: OidcSession;
  let auth: AuthService;
  let mock: HttpTestingController;
  let navigate: jasmine.Spy;

  beforeEach(() => {
    client = jasmine.createSpyObj('Keycloak', ['updateToken', 'logout', 'clearToken']);
    const now = Math.floor(Date.now() / 1000);
    Object.assign(client, { token: 'first', tokenParsed: { iat: now, exp: now + 300 } });
    client.updateToken.and.resolveTo(false);
    client.clearToken.and.callFake(async () => { client.token = undefined; });
    session = new OidcSession(client);
    TestBed.configureTestingModule({ providers: [
      ...appConfig.providers, provideHttpClientTesting(),
      { provide: OidcSession, useValue: session },
      { provide: MatSnackBar, useValue: { open() {} } }
    ] });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    mock = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
  });

  afterEach(async () => {
    await session.end();
    mock.verify();
  });

  it('keeps chats closed until /me succeeds and uses the returned ID', fakeAsync(() => {
    const guard = TestBed.inject(AuthGuard);
    const decision = jasmine.createSpy();
    guard.canActivate().subscribe(decision);
    flushMicrotasks();
    expect(decision).not.toHaveBeenCalled();
    mock.expectOne('/api/users/me').flush(null, { status: 503, statusText: 'Unavailable' });
    expect(auth.ready).toBeFalse();
    expect(decision.calls.mostRecent().args[0].toString()).toBe('/login');
    guard.canActivate().subscribe(decision);
    flushMicrotasks();
    const me = mock.expectOne('/api/users/me');
    expect(me.request.headers.get('Authorization')).toBe('Bearer first');
    me.flush({ id: 17 });
    expect(decision).toHaveBeenCalledWith(true);
    expect(auth.getUserId()).toBe(17);
  }));

  it('discards a refresh that finishes after logout and never sends the waiting request', fakeAsync(() => {
    let finish!: () => void;
    client.updateToken.and.callFake(() => new Promise(resolve => {
      finish = () => { client.token = 'late'; resolve(true); };
    }));
    TestBed.inject(HttpClient).get('/api/chats').subscribe();
    auth.logout();
    flushMicrotasks();
    expect(client.logout).toHaveBeenCalledTimes(1);
    finish();
    flushMicrotasks();
    expect(client.token).toBeUndefined();
    expect(auth.getAccessToken()).toBeNull();
    expect(navigate).toHaveBeenCalledTimes(1);
    mock.expectNone('/api/chats');
  }));

  it('ignores a stale 401 but closes the session on a current Chat rejection', fakeAsync(() => {
    const send = () => {
      TestBed.inject(HttpClient).get('/api/chats').subscribe({ error() {} });
      flushMicrotasks();
      return mock.expectOne('/api/chats');
    };
    const old = send();
    client.token = 'next';
    const current = send();
    for (const request of [old, current]) {
      expect(auth.getAccessToken()).toBe('next');
      request.flush({
        status: 401, title: 'Denied', code: 'authentication_required', type: '/problems/authentication_required'
      }, { status: 401, statusText: 'Denied', headers: new HttpHeaders({ 'Content-Type': 'application/problem+json' }) });
    }
    flushMicrotasks();
    expect(auth.getAccessToken()).toBeNull();
    expect(client.logout).not.toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledTimes(1);
  }));
});
