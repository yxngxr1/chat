import { ErrorHandler } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Router } from '@angular/router';
import { EMPTY, of } from 'rxjs';
import { appConfig } from '../app.config';
import { HeaderComponent } from '../components/header/header.component';
import { LoginComponent } from '../components/login/login.component';
import { ChatDetailsDialogComponent } from '../components/chat-details-dialog/chat-details-dialog.component';
import { ChatPageComponent } from '../components/chat-page/chat-page.component';
import { AuthService } from './auth.service';
import { StorageService } from './storage.service';
import { WebSocketService } from './WebSocket.service';
import { ChatService } from './chat.service';
import { httpError } from './http-errors';

const mime = 'application/problem+json; charset=UTF-8';
const problem = (status: number, code: string) => ({
  type: '/problems/' + code, status, code, title: 'private-marker'
});
const rejected = problem(401, 'authentication_required');
const response = (status: number, type = mime) => ({
  status, statusText: 'failed', headers: new HttpHeaders({ 'Content-Type': type })
});

describe('Chat HTTP errors', () => {
  let http: HttpClient;
  let mock: HttpTestingController;
  let storage: Map<string, string>;
  let open: jasmine.Spy;
  let navigate: jasmine.Spy;
  const token = 'header.' + btoa('{"id":42}') + '.signature';

  beforeEach(() => {
    storage = new Map();
    open = jasmine.createSpy();
    TestBed.configureTestingModule({
      providers: [
        ...appConfig.providers, provideHttpClientTesting(), provideNoopAnimations(),
        { provide: StorageService, useValue: {
          getItem: (key: string) => storage.get(key) ?? null,
          setItem: (key: string, value: string) => storage.set(key, value),
          removeItem: (key: string) => storage.delete(key)
        } },
        { provide: MatSnackBar, useValue: { open } },
        { provide: MAT_DIALOG_DATA, useValue: { chat: { id: 7 }, users: [] } },
        { provide: MatDialogRef, useValue: {} },
        { provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(true) }) } },
        { provide: WebSocketService, useValue: { getMessages: () => EMPTY, events$: EMPTY, disconnect() {}, connect() {} } }
      ]
    });
    http = TestBed.inject(HttpClient);
    mock = TestBed.inject(HttpTestingController);
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  });

  afterEach(() => mock.verify());

  it('uses the code regardless of title and ignores extensions', () => {
    for (const [status, code] of [[400, 'invalid_request'], [401, 'authentication_required'],
      [403, 'invalid_credentials'], [403, 'access_denied'], [404, 'not_found'],
      [409, 'client_message_id_conflict'], [410, 'resync_required'], [500, 'internal_error']] as const) {
      const body = problem(status, code);
      const parse = (error: unknown) => httpError(new HttpErrorResponse({ ...response(status), error }));
      expect(parse(body).code).toBe(code);
      expect(parse({ ...body, title: 'changed', extra: 1 })).toEqual(parse(body));
      expect(parse(body).message).not.toContain('private-marker');
    }
  });

  it('keeps the session on proxy, legacy, malformed, unknown and network failures', () => {
    storage.set('accessToken', token);
    const cases: [unknown, number, string][] = [
      ['private-marker', 401, 'text/plain'], [null, 401, ''], ['<html>private-marker</html>', 401, 'text/html'],
      [null, 403, ''], ['private-marker', 403, 'text/plain'], [rejected, 401, 'application/json'],
      [{ ...rejected, type: '/other' }, 401, mime], [{ ...rejected, title: '' }, 401, mime],
      [{ ...rejected, status: 403 }, 401, mime], [rejected, 403, mime], [problem(401, 'unknown'), 401, mime]
    ];
    for (const [body, status, type] of cases) {
      http.get('/api/test').subscribe({ error: error => {
        expect(httpError(error).code).toBeUndefined();
        TestBed.inject(ErrorHandler).handleError(error);
      } });
      mock.expectOne('/api/test').flush(body as object, response(status, type));
      expect(open.calls.mostRecent().args[0]).not.toContain('private-marker');
    }
    http.get('/api/test').subscribe({ error: () => {} });
    mock.expectOne('/api/test').error(new ProgressEvent('error'));
    expect(open.calls.mostRecent().args[0]).toContain('Нет связи');
    expect(open).toHaveBeenCalledTimes(cases.length + 1);
    expect(storage.get('accessToken')).toBe(token);
    expect(navigate).not.toHaveBeenCalled();
  });

  it('does not send credentials or apply Chat actions to another origin', () => {
    storage.set('accessToken', token);
    const url = 'https://other.invalid/api/test';
    http.get(url).subscribe({ error: () => {} });
    const request = mock.expectOne(url);
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush(rejected, response(401));
    expect(storage.get('accessToken')).toBe(token);
    expect(navigate).not.toHaveBeenCalled();
  });

  it('ignores a late 401 and logs out only once for two current 401s', () => {
    const auth = TestBed.inject(AuthService);
    storage.set('accessToken', 'old');
    const logout = spyOn(auth, 'logout').and.callThrough();
    const send = () => {
      http.get('/api/test').subscribe({ error: () => {} });
      return mock.expectOne('/api/test');
    };
    const previous = send();
    storage.set('accessToken', token);
    previous.flush(rejected, response(401));
    expect(logout).not.toHaveBeenCalled();
    const requests = [send(), send()];
    for (const req of requests) {
      expect(req.request.headers.get('Authorization')).toBe('Bearer ' + token);
      expect(req.request.headers.get('Accept')).toContain('application/problem+json');
      req.flush(rejected, response(401));
    }
    expect(logout).toHaveBeenCalledTimes(1);
    expect(open).toHaveBeenCalledTimes(1);
    expect(storage.size).toBe(0);
  });

  it('ends the session on an authenticated getMe rejection and cancels outstanding chat loads', () => {
    storage.set('accessToken', token);
    const header = TestBed.createComponent(HeaderComponent);
    const page = TestBed.createComponent(ChatPageComponent);
    const chats = mock.expectOne('/api/chats');
    mock.expectOne('/api/users/me').flush(rejected, response(401));
    header.detectChanges();
    expect(header.nativeElement.querySelector('button[aria-label="Выйти"]')).toBeNull();
    expect(navigate).toHaveBeenCalledOnceWith(['/login']);
    expect(open).toHaveBeenCalledTimes(1);
    expect(storage.size).toBe(0);
    page.destroy();
    expect(chats.cancelled).toBeTrue();
  });

  it('uses inline feedback only for login, registration and chat edits', () => {
    const login = TestBed.createComponent(LoginComponent).componentInstance;
    storage.set('accessToken', 'old');
    login.onLoginSubmit();
    const request = mock.expectOne('/api/auth/access_token');
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush(problem(403, 'invalid_credentials'), response(403));
    expect(login.loginError).toContain('пароль');
    login.onRegisterSubmit();
    const register = mock.expectOne('/api/users');
    expect(register.request.headers.has('Authorization')).toBeFalse();
    register.flush('private-marker', response(400, 'text/plain'));
    expect(login.registrationError).toBe('Некорректный запрос.');
    const dialog = TestBed.createComponent(ChatDetailsDialogComponent).componentInstance;
    dialog.isEditing = true;
    dialog.saveChanges();
    mock.expectOne('/api/chats/7').flush(problem(403, 'access_denied'), response(403));
    expect(dialog.errorMessage).toContain('Нет доступа');
    expect(open).not.toHaveBeenCalled();
  });

  for (const status of [0, 500]) {
    it('allows manual logout when the first getMe fails with ' + status, () => {
      storage.set('accessToken', token);
      storage.set('refreshToken', 'refresh');
      const header = TestBed.createComponent(HeaderComponent);
      const me = mock.expectOne('/api/users/me');
      if (status === 0) me.error(new ProgressEvent('error'));
      else me.flush(problem(500, 'internal_error'), response(status));
      header.detectChanges();
      expect(storage.size).toBe(2);
      expect(navigate).not.toHaveBeenCalled();
      header.nativeElement.querySelector('button[aria-label="Выйти"]').click();
      expect(storage.size).toBe(0);
      expect(navigate).toHaveBeenCalledWith(['/login']);
    });
  }

  it('cancels the previous profile and reloads chats on re-entry after a legacy 403', () => {
    storage.set('accessToken', token);
    const auth = TestBed.inject(AuthService);
    const me = mock.expectOne('/api/users/me');
    const first = TestBed.createComponent(ChatPageComponent);
    mock.expectOne('/api/chats').flush(null, response(403, ''));
    auth.logout();
    first.destroy();
    expect(me.cancelled).toBeTrue();
    auth.login({ accessToken: token, refreshToken: 'new' });
    mock.expectOne('/api/users/me').flush({ id: 42 });
    const second = TestBed.createComponent(ChatPageComponent);
    let ids: number[] = [];
    second.debugElement.injector.get(ChatService).chats$.subscribe(chats => ids = chats.map(chat => chat.id));
    mock.expectOne('/api/chats').flush([{ id: 7 }]);
    expect(ids).toEqual([7]);
  });
});
