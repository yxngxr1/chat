import { fakeAsync, flushMicrotasks, tick } from '@angular/core/testing';
import { Subject, of } from 'rxjs';
import { Client } from '@stomp/stompjs';
import { AuthService } from './auth.service';
import { WebSocketService } from './WebSocket.service';
import { UserDetailsDialogComponent } from '../components/user-details-dialog/user-details-dialog.component';
import { ChatDialogComponent } from '../components/chat-dialog/chat-dialog.component';
import { LoginResponse } from '../api';

describe('Legacy chat sessions', () => {
  const token = (id: number, tag: string) => 'header.' + btoa(JSON.stringify({
    id, exp: Math.floor(Date.now() / 1000) + 60
  })) + '.' + tag;
  const pair = (id: number, tag: string) => ({ accessToken: token(id, tag), refreshToken: tag });
  const user = { id: 7, createdAt: '2026-01-01T00:00:00Z', username: 'name', email: 'name@example.test' };
  const draft = 'ещё не отправлено';
  let auth: AuthService;
  let ws: WebSocketService;
  let storage: Map<string, string>;
  let navigate: jasmine.Spy;
  let open: jasmine.Spy;
  let update: jasmine.Spy;
  let result: Subject<LoginResponse>;
  let editor: UserDetailsDialogComponent;

  beforeEach(() => {
    storage = new Map(Object.entries(pair(7, 'initial')));
    navigate = jasmine.createSpy();
    open = jasmine.createSpy();
    result = new Subject<LoginResponse>();
    update = jasmine.createSpy().and.returnValue(result);
    const api = { apiService: { getMe: () => of(user), updateUser: update } };
    auth = new AuthService({ navigate } as any, {
      getItem: key => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: key => storage.delete(key)
    }, api as any);
    ws = new WebSocketService({ open } as any, auth);
    editor = new UserDetailsDialogComponent({ close() {} } as any, { user }, api as any, auth);
    editor.isEditing = true;
  });

  afterEach(() => {
    ws.disconnect();
    auth.ngOnDestroy();
  });

  for (const id of [null, 8, 7]) {
    it('ignores a delayed PUT after logout or a new login (' + id + ')', () => {
      editor.saveChanges();
      storage = new Map(id ? Object.entries(pair(id, 'other')) : []);
      const current = new Map(storage);
      result.next(pair(7, 'late'));
      expect(storage).toEqual(current);
      expect(navigate).not.toHaveBeenCalled();
    });
  }

  it('does not send an edit if the session changed before Save', () => {
    storage.set('accessToken', token(7, 'other'));
    editor.saveChanges();
    expect(update).not.toHaveBeenCalled();
  });

  it('rotates one subscription without navigating or publishing a draft twice', fakeAsync(() => {
    const clients: Client[] = [];
    spyOn(Client.prototype, 'activate').and.callFake(function (this: Client) { clients.push(this); });
    spyOn(Client.prototype, 'deactivate').and.resolveTo();
    const subscribe = spyOn(Client.prototype, 'subscribe');
    const publish = spyOn(Client.prototype, 'publish');
    spyOnProperty(Client.prototype, 'connected').and.returnValue(true);
    const chat = Object.assign(Object.create(ChatDialogComponent.prototype), {
      newMessage: draft, curId: 7, chatId: 1, wsService: ws, authService: auth
    });
    ws.connect(7);
    flushMicrotasks();
    clients[0].beforeConnect(clients[0]);
    clients[0].onConnect({} as any);
    editor.saveChanges();
    result.next(pair(7, 'updated'));
    chat.sendMessage();
    expect(chat.newMessage).toBe(draft);
    expect(open).toHaveBeenCalled();
    expect(publish).not.toHaveBeenCalled();
    flushMicrotasks();
    expect(clients.length).toBe(2);
    clients[0].onConnect({} as any);
    clients[1].beforeConnect(clients[1]);
    clients[1].onConnect({} as any);
    expect(clients[1].connectHeaders['Authorization']).toBe('Bearer ' + storage.get('accessToken'));
    expect(subscribe).toHaveBeenCalledTimes(2);
    expect(navigate).not.toHaveBeenCalled();
    publish.and.throwError('offline');
    chat.sendMessage();
    expect(chat.newMessage).toBe(draft);
    publish.and.stub();
    chat.sendMessage();
    expect(chat.newMessage).toBe('');
    storage.set('accessToken', token(7, 'next'));
    window.dispatchEvent(new StorageEvent('storage', { key: 'accessToken' }));
    flushMicrotasks();
    expect(clients.length).toBe(3);
    ws.disconnect();
    tick(61000);
    expect(navigate).toHaveBeenCalledWith(['/login']);
    expect(clients.length).toBe(3);
  }));
});
