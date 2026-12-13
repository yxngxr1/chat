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
import { WebSocketService } from '../../services/WebSocket.service';
import { ChatDialogComponent } from './chat-dialog.component';

describe('ChatDialogComponent history', () => {
  let fixture: ComponentFixture<ChatDialogComponent>;
  let component: ChatDialogComponent;
  let mock: HttpTestingController;
  const route = new BehaviorSubject(convertToParamMap({id: 7}));
  const incoming = new Subject<MessageDTO>();
  const message = (id: number, sentAt: string, chatId = 7): MessageDTO =>
    ({id, chatId, sentAt, updateAt: null, senderId: 1, content: 'hello'});
  const request = (path: string) => mock.expectOne(req => req.url.endsWith('/api/' + path));
  const history = (id = 7) => request('messages/chat/' + id);
  const metadata = (id: number) => {
    request('chats/' + id).flush({id, name: 'chat'});
    request('users/chat/' + id).flush([]);
  };

  beforeEach(() => {
    route.next(convertToParamMap({id: 7}));
    TestBed.configureTestingModule({
      imports: [ChatDialogComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        {provide: ActivatedRoute, useValue: {paramMap: route}},
        {provide: AuthService, useValue: {getUserId: () => 1}},
        {provide: MessageService, useValue: {newMessage$: incoming}},
        {provide: ChatService, useValue: {}}, {provide: WebSocketService, useValue: {}},
        {provide: MatDialog, useValue: {}}, {provide: Router, useValue: {}}
      ]
    });
    mock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ChatDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    metadata(7);
  });

  afterEach(() => mock.verify());

  for (const [instant, utc, moscow] of [
    ['2026-12-13T23:59:59.123456Z', '13.12.2026 | 23:59:59', '14.12.2026 | 02:59:59'],
    ['2021-01-01T22:15:30.123456Z', '01.01.2021 | 22:15:30', '02.01.2021 | 01:15:30']
  ]) {
    it('displays the browser calendar day and year for ' + instant, () => {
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
});
