import { Injectable } from '@angular/core';
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { Subject, Subscription } from 'rxjs';
import { environment } from '../../environment';
import { MatSnackBar } from '@angular/material/snack-bar';
import { MessageDTO } from '../api';
import { AuthService } from './auth.service';

@Injectable({ providedIn: 'root' })
export class WebSocketService {
  private readonly messageSubject = new Subject<MessageDTO>();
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

  private stop(): void {
    ++this.generation;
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
