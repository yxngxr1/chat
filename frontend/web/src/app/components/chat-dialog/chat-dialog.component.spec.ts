import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, convertToParamMap, Router } from '@angular/router';
import { BehaviorSubject, Subject } from 'rxjs';
import { MessageDTO } from '../../api';
import { AuthService } from '../../services/auth.service';
import { ChatService } from '../../services/chat.service';
import { MessageService } from '../../services/message.service';
import { DeliveryEvent, WebSocketService } from '../../services/WebSocket.service';
import { ChatDialogComponent } from './chat-dialog.component';

describe('ChatDialogComponent history', () => {
  let fixture: ComponentFixture<ChatDialogComponent>;
  let component: ChatDialogComponent;
  let mock: HttpTestingController;
  const route = new BehaviorSubject(convertToParamMap({id: 7}));
  const incoming = new Subject<MessageDTO>();
  const events = new Subject<DeliveryEvent>();
  const active = new Subject<boolean>();
  const message = (id: number, sentAt: string, chatId = 7): MessageDTO =>
    ({id, createdPosition: id, chatId, sentAt, updateAt: null, senderId: 1, content: 'hello'});
  const request = (path: string) => mock.expectOne(req => req.url.endsWith('/api/' + path));
  const history = (id = 7) => request('messages/chat/' + id);
  const metadata = (id: number) => {
    request('chats/' + id).flush({id, name: 'chat'});
    request('users/chat/' + id).flush([]);
  };

  function open(oidc = false) {
    route.next(convertToParamMap({id: 7}));
    TestBed.configureTestingModule({
      imports: [ChatDialogComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        {provide: ActivatedRoute, useValue: {paramMap: route}},
        {provide: AuthService, useValue: {getUserId: () => 1, oidc, isAuthenticated$: active}},
        {provide: MessageService, useValue: {newMessage$: incoming}},
        {provide: ChatService, useValue: {}}, {provide: WebSocketService, useValue: {events$: events}},
        {provide: MatDialog, useValue: {}}, {provide: Router, useValue: {}}
      ]
    });
    mock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ChatDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    metadata(7);
  }

  afterEach(() => mock.verify());

  for (const [instant, utc, moscow] of [
    ['2026-12-13T23:59:59.123456Z', '13.12.2026 | 23:59:59', '14.12.2026 | 02:59:59'],
    ['2021-01-01T22:15:30.123456Z', '01.01.2021 | 22:15:30', '02.01.2021 | 01:15:30']
  ]) {
    it('displays the browser calendar day and year for ' + instant, () => {
      open();
      history().flush([message(1, instant)]);
      fixture.detectChanges();
      const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
      const local = new Date(instant);
      const two = (n: number) => String(n).padStart(2, '0');
      const date = [two(local.getDate()), two(local.getMonth() + 1), local.getFullYear()].join('.');
      const time = [local.getHours(), local.getMinutes(), local.getSeconds()].map(two).join(':');
      const expected = zone === 'UTC' ? utc : zone === 'Europe/Moscow' ? moscow : date + ' | ' + time;
      expect(fixture.nativeElement.querySelector('.timestamp').textContent.trim()).toBe(expected);
      expect(component.messages$.value[0].sentAt).toBe(instant);
      console.info('History time zone', zone, expected);
    });
  }

  it('keeps the HTTP cursor and merges both delivery orders without duplicates', () => {
    open();
    const second = '2026-12-13T23:59:59';
    const a = message(3, second + '.123001Z');
    const b = message(2, second + '.123Z');
    const c = message(1, second + 'Z');
    const first = history();
    expect(first.request.params.has('localDateTime')).toBeFalse();
    incoming.next(a);
    first.flush([a, b]);
    incoming.next(b);
    component.loadMoreMessages();
    component.loadMoreMessages();
    const more = history();
    expect(more.request.params.get('localDateTime')).toBe(b.sentAt);
    incoming.next(message(4, second + '.123002Z'));
    more.flush([c]);
    expect(component.messages$.value.map(m => m.id)).toEqual([4, 3, 2, 1]);
    component.loadMoreMessages();
    const last = history();
    expect(last.request.params.get('localDateTime')).toBe(c.sentAt);
    last.flush([]);
    component.loadMoreMessages();
    expect(component.hasMore).toBeFalse();
  });

  it('cancels stale requests and resets the cursor on navigation', () => {
    open();
    const first = history();
    route.next(convertToParamMap({id: 8}));
    expect(first.cancelled).toBeTrue();
    metadata(8);
    const older = message(8, '2026-12-13T23:59:59.123456Z', 8);
    history(8).flush([older]);
    component.loadMoreMessages();
    const page = history(8);
    expect(page.request.params.get('localDateTime')).toBe(older.sentAt);
    route.next(convertToParamMap({id: 9}));
    expect(page.cancelled).toBeTrue();
    metadata(9);
    const current = history(9);
    expect(current.request.params.has('localDateTime')).toBeFalse();
    current.flush([]);
    incoming.next(older);
    expect(component.messages$.value).toEqual([]);
  });

  describe('OIDC', () => {
    const saved = message(5, '2026-12-13T23:59:59.123456Z');
    const created = { type: 'message.created', chatId: 7, messageId: saved.id } as const;
    beforeEach(() => open(true));

    for (const getFirst of [true, false]) {
      it('shows one saved message when ' + (getFirst ? 'history' : 'POST') + ' arrives first', () => {
        history().flush([]);
        component.newMessage = saved.content;
        component.sendMessage();
        component.sendMessage();
        const post = history();
        expect(post.request.method).toBe('POST');
        expect(post.request.body).toEqual({content: saved.content});
        expect(component.newMessage).toBe(saved.content);
        expect(component.messages$.value).toEqual([]);
        if (getFirst) {
          events.next(created);
          history().flush([saved]);
          component.newMessage = 'next draft';
        }
        post.flush(saved);
        expect(component.newMessage).toBe(getFirst ? 'next draft' : '');
        expect(component.messages$.value).toEqual([saved]);
        events.next(created);
        const latest = history();
        expect(latest.request.method).toBe('GET');
        expect(latest.request.params.has('localDateTime')).toBeFalse();
        latest.flush([saved]);
        expect(component.messages$.value).toEqual([saved]);
      });
    }

    it('keeps the draft on failure and never posts it during reconnect or navigation', () => {
      history().flush([]);
      component.newMessage = '  draft  ';
      component.sendMessage();
      const post = history();
      expect(post.request.body).toEqual({content: '  draft  '});
      post.error(new ProgressEvent('error'));
      events.next({type: 'ready'});
      const refresh = history();
      expect(refresh.request.method).toBe('GET');
      expect(component.newMessage).toBe('  draft  ');
      component.sendMessage();
      const retry = history();
      route.next(convertToParamMap({id: 8}));
      expect(retry.cancelled && refresh.cancelled).toBeTrue();
      expect(component.newMessage).toBe('');
      expect(component.sending).toBeFalse();
      metadata(8);
      events.next(created);
      const latest = history(8);
      active.next(false);
      expect(latest.cancelled).toBeTrue();
      events.next({type: 'ready'});
    });

    it('discards stale snapshots and reflects edits and removals', () => {
      const initial = history();
      component.newMessage = saved.content;
      component.sendMessage();
      history().flush(saved);
      expect(initial.cancelled).toBeTrue();
      const stale = history();
      events.next({type: 'resync_required'});
      expect(stale.cancelled).toBeTrue();
      history().flush([saved]);
      events.next({...created, type: 'message.updated'});
      history().flush([{...saved, content: 'edited'}]);
      expect(component.messages$.value[0].content).toBe('edited');
      events.next({...created, type: 'message.deleted'});
      history().flush([]);
      expect(component.messages$.value).toEqual([]);
    });

    it('retains the older page and its exact cursor across overlapping snapshots', () => {
      const page = Array.from({length: 100}, (_, i) => message(105 - i, '2026-12-14T00:00:00.' + (123999 - i) + 'Z'));
      history().flush(page);
      component.loadMoreMessages();
      const more = history();
      events.next({type: 'ready'});
      const newer = message(106, '2026-12-14T00:00:01Z');
      history().flush([newer, ...page.slice(0, -1)]);
      more.flush([saved]);
      expect(component.messages$.value).toEqual([newer, ...page, saved]);
      component.loadMoreMessages();
      const next = history();
      expect(next.request.params.get('localDateTime')).toBe(saved.sentAt);
      next.flush([]);
    });
  });
});
