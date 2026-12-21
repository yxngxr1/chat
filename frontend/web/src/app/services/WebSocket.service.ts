import { Injectable } from '@angular/core';
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { Subject, Subscription } from 'rxjs';
import { environment } from '../../environment';
import { MatSnackBar } from '@angular/material/snack-bar';
import { MessageDTO } from '../api';
import { AuthService } from './auth.service';

export type DeliveryEvent =
  | { type: 'ready' | 'resync_required' }
  | { type: 'read', chatId: number }
  | { type: 'message.created' | 'message.updated' | 'message.deleted', chatId: number, messageId: number };

@Injectable({ providedIn: 'root' })
export class WebSocketService {
  private readonly messageSubject = new Subject<MessageDTO>();
  private readonly delivery = new Subject<DeliveryEvent>();
  readonly events$ = this.delivery.asObservable();
  private socket?: WebSocket;
  private reconnect?: ReturnType<typeof setTimeout>;
  private changes?: Subscription;
  private client?: Client;
  private token?: string;
  private generation = 0;
  private stopped = Promise.resolve();

  constructor(private snackBar: MatSnackBar, private auth: AuthService) {}

  connect(userId: number): void {
    this.disconnect();
    this.changes = this.auth.accessToken$.subscribe(token => {
      this.stop();
      const version = this.generation;
      if (this.auth.oidc) {
        if (token) void this.stopped.then(() => this.connectDelivery(userId, version));
        return;
      }
      if (!this.auth.matches(token, userId)) return;
      void this.stopped.then(() => {
        const current = () => version === this.generation && this.auth.matches(token, userId);
        if (!current()) return;
        const client = new Client({
          webSocketFactory: () => new SockJS(`${environment.apiUrl}/ws`),
          beforeConnect: () => {
            if (!current()) {
              void client.deactivate({ force: true });
              return;
            }
            client.connectHeaders = { Authorization: 'Bearer ' + this.auth.getAccessToken() };
          },
          onConnect: () => {
            if (!current()) return;
            client.subscribe(`/user/${userId}/queue/messages`, frame => {
              if (current()) this.handleIncomingMessage(frame, userId);
            });
          }
        });
        this.token = token;
        this.client = client;
        client.activate();
      });
    });
  }

  private async connectDelivery(userId: number, version: number): Promise<void> {
    if (version !== this.generation || !this.auth.oidc) return;
    const token = await this.auth.oidc.accessToken();
    // Refresh can start a new connection while accessToken() is pending.
    if (version !== this.generation || !this.auth.matches(token, userId)) return;

    const socket = new WebSocket(`wss://${location.host}/ws/events`);
    this.socket = socket;
    let ready = false;
    socket.onopen = () => {
      if (this.socket !== socket || !this.auth.matches(token, userId)) {
        socket.close();
        return;
      }
      socket.send(JSON.stringify({ type: 'auth', protocol: 1, token }));
    };
    socket.onmessage = ({ data }) => {
      if (this.socket !== socket || !this.auth.matches(token, userId)) return;
      let frame;
      try {
        frame = JSON.parse(data);
      } catch {
        return;
      }
      if (frame?.type === 'ready' && frame.protocol === 1) {
        ready = true;
        this.delivery.next({ type: 'ready' });
      } else if (ready && frame?.type === 'resync_required') {
        this.delivery.next({ type: 'resync_required' });
      } else if (ready && frame?.type === 'read'
          && Number.isSafeInteger(frame.chatId) && frame.chatId > 0
          && Number.isSafeInteger(frame.readPosition) && frame.readPosition > 0
          && typeof frame.eventId === 'string'
          && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(frame.eventId)) {
        // The frame has no reader ID. Only receipts can identify who has read.
        this.delivery.next({ type: 'read', chatId: frame.chatId });
      } else if (ready && ['message.created', 'message.updated', 'message.deleted'].includes(frame?.type)
          && Number.isSafeInteger(frame.chatId) && frame.chatId > 0
          && Number.isSafeInteger(frame.messageId) && frame.messageId > 0) {
        this.delivery.next({ type: frame.type, chatId: frame.chatId, messageId: frame.messageId });
      }
    };
    socket.onclose = ({ code, reason }) => {
      if (this.socket !== socket) return;
      this.socket = undefined;
      // Wait for a new token instead of retrying rejected credentials.
      if (code === 1008 && (reason === 'unauthorized' || reason === 'unsupported_version')) return;
      this.reconnect = setTimeout(() => void this.connectDelivery(userId, version), 1500);
    };
  }

  private stop(): void {
    ++this.generation;
    clearTimeout(this.reconnect);
    if (this.socket) {
      const socket = this.socket;
      this.socket = undefined;
      this.stopped = new Promise<void>(resolve => socket.onclose = () => resolve());
      socket.close();
    }
    if (this.client) this.stopped = this.client.deactivate({ force: true });
    this.client = undefined;
    this.token = undefined;
  }

  disconnect(): void {
    this.changes?.unsubscribe();
    this.stop();
  }

  sendMessage(payload: { senderId: number | null, chatId: number | null, content: string }): boolean {
    if (!navigator.onLine || payload.senderId === null || payload.chatId === null ||
        !this.token || !this.auth.matches(this.token, payload.senderId) || !this.client?.connected) {
      this.snackBar.open('Нет соединения с чатом. Текст сохранён.', 'Закрыть', { duration: 3000 });
      return false;
    }
    try {
      this.client.publish({ destination: '/app/chat', body: JSON.stringify(payload) });
      return true;
    } catch {
      this.snackBar.open('Не удалось отправить сообщение. Текст сохранён.', 'Закрыть', { duration: 3000 });
      return false;
    }
  }

  private handleIncomingMessage(message: any, userId: number): void {
    const receivedData = JSON.parse(message.body);

    if (receivedData.error) {
        this.snackBar.open(`${receivedData.error}`, 'Закрыть', {
            duration: 3000,
            verticalPosition: 'top',
            horizontalPosition: 'center'
        });
        return;
    }

    const receivedMessage: MessageDTO = receivedData;
    this.messageSubject.next(receivedMessage);

    if (receivedMessage.senderId !== Number(userId)) {
        this.snackBar.open(`${receivedMessage.senderId}: ${receivedMessage.content}`, 'Закрыть', {
            duration: 3000,
            verticalPosition: 'top',
            horizontalPosition: 'center'
        });
    }
  }

  getMessages() {
    return this.messageSubject.asObservable();
  }
}
