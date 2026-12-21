import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DestroyRef, Injectable } from '@angular/core';
import { BehaviorSubject, catchError, EMPTY, Observable } from 'rxjs';
import { ApiService } from './api.service'; // Сервис для API-запросов
import { ChatDTO } from '../api';
import { ChatUnreadDto } from '../models/chat.unread';
import { WebSocketService } from './WebSocket.service';

@Injectable()
export class ChatService {
  private chatsSubject = new BehaviorSubject<ChatUnreadDto[]>([]); 
  chats$ = this.chatsSubject.asObservable(); 

  constructor(
    private destroyRef: DestroyRef,
    private api: ApiService,
    private wsService: WebSocketService,
  ) {
    this.loadChats();
    this.subscribeToMessages();
  }

  private loadChats(): void {
    this.api.apiService.getAllChatsByUser().pipe(
      takeUntilDestroyed(this.destroyRef),
      catchError(() => EMPTY)
    ).subscribe(chats => this.chatsSubject.next(chats.map(chat => ({ ...chat, unreadCount: 0 }))));
  }

  loadChat(chatId: number): Observable<ChatDTO> {
    return this.api.apiService.getChatById(chatId).pipe(
      takeUntilDestroyed(this.destroyRef),
      catchError(() => EMPTY)
    );
  }

  addChat(newChat: ChatDTO): void {
    const currentChats = this.chatsSubject.getValue();
    if (!currentChats.some(chat => chat.id === newChat.id)) {
      this.chatsSubject.next([newChat, ...currentChats]);
    }
  }

  deleteChat(chatId: number): void {
    const currentChats = this.chatsSubject.getValue();
    const updatedChats = currentChats.filter(chat => chat.id !== chatId);
    this.chatsSubject.next(updatedChats);
  }

  updateChats(chats: ChatUnreadDto[]) {
    this.chatsSubject.next(chats);
  }

  private subscribeToMessages() {
    this.wsService.getMessages().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(message => {
      this.loadMissingChat(message.chatId);
      this.updateUnreadCount(message.chatId);
    });
    this.wsService.events$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(event => {
      if (event.type === 'message.created') this.loadMissingChat(event.chatId);
    });
  }

  private loadMissingChat(chatId: number) {
    if (!this.chatsSubject.value.some(chat => chat.id === chatId)) {
      this.loadChat(chatId).subscribe(chat => this.addChat(chat));
    }
  }

  private updateUnreadCount(chatId: number) {
    const currentChats = this.chatsSubject.getValue();
    const chatIndex = currentChats.findIndex(chat => chat.id === chatId);

    if (chatIndex !== -1) {
      currentChats[chatIndex].unreadCount = (currentChats[chatIndex].unreadCount || 0) + 1;
      this.chatsSubject.next([...currentChats]); 
    }
  }

  public resetUnreadCount(chatId: number) {
    const currentChats = this.chatsSubject.getValue();
    const chatIndex = currentChats.findIndex(chat => chat.id === chatId);
  
    if (chatIndex !== -1) {
      currentChats[chatIndex].unreadCount = 0;
      this.updateChats([...currentChats]);
    }
  }
  
}
