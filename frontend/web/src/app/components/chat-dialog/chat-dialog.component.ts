import { Component, OnInit, ViewChild } from '@angular/core';
import { MatListModule } from '@angular/material/list';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { ActivatedRoute, Router } from '@angular/router';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatIconModule } from '@angular/material/icon';
import { BehaviorSubject, finalize, forkJoin, of, Subscription } from 'rxjs';
import { AuthService } from '../../services/auth.service';
import { ConfirmationDialogComponent } from '../confirmation-dialog/confirmation-dialog.component';
import { MatDialog } from '@angular/material/dialog';
import { MatRipple } from '@angular/material/core';
import { ChatDetailsDialogComponent } from '../chat-details-dialog/chat-details-dialog.component';
import {CdkMenu, CdkMenuItem, CdkContextMenuTrigger} from '@angular/cdk/menu';
import { EditMessageDialogComponent } from '../edit-message-dialog/edit-message-dialog.component';
import { MatMenuModule, MatMenuTrigger } from '@angular/material/menu';
import { ChatDTO, MessageDTO, UserDTO } from '../../api';
import { ApiService } from '../../services/api.service';
import { AddUsersDialogComponent } from '../add-users-dialog/add-users-dialog.component';
import { MatFormFieldModule, MatHint } from '@angular/material/form-field';
import { WebSocketService } from '../../services/WebSocket.service';
import { ChatService } from '../../services/chat.service';
import { MessageService } from '../../services/message.service';

const pageSize = 100;

@Component({
  selector: 'app-chat-dialog',
  standalone: true,
  imports: [
    MatListModule, 
    MatInputModule, 
    MatButtonModule, 
    CommonModule, 
    FormsModule, 
    MatIconModule,
    MatRipple,
    MatMenuModule,
    CdkContextMenuTrigger,
    CdkMenu, 
    CdkMenuItem,
    MatFormFieldModule,
    MatHint
  ],
  templateUrl: './chat-dialog.component.html',
  styleUrl: './chat-dialog.component.scss'
})
export class ChatDialogComponent implements OnInit {
  @ViewChild(MatMenuTrigger) messageMenu!: MatMenuTrigger;

  chatId: number | null = null;
  chat: ChatDTO | null = null;
  users: UserDTO[] | null = null;
  usersMap: Map<number, UserDTO> = new Map();
  messages$ = new BehaviorSubject<MessageDTO[]>([]);
  private readonly subscriptions = new Subscription();
  private chatRequests = new Subscription();
  private latest?: Subscription;
  private older?: Subscription;
  private before?: string;
  sending = false;
  loading = false;
  hasMore = false;
  selectedMessage: MessageDTO | null = null;
  newMessage = '';
  curId: number | null = null;
  showErrorHint = false;

  constructor(
    private route: ActivatedRoute,
    private authService: AuthService,
    private api: ApiService,
    private dialog: MatDialog,
    private router: Router,
    private wsService: WebSocketService,
    private chatService: ChatService,
    private messageService: MessageService,
  ) {}

  ngOnInit() {
    this.curId = this.authService.getUserId();
    this.subscriptions.add(this.route.paramMap.subscribe(params => {
      this.chatRequests.unsubscribe();
      this.chatRequests = new Subscription();
      this.chat = null;
      this.users = null;
      this.usersMap.clear();
      this.messages$.next([]);
      this.selectedMessage = null;
      this.newMessage = '';
      this.showErrorHint = false;
      this.before = undefined;
      this.hasMore = false;

      const id = params.get('id');
      this.chatId = id === null ? null : Number(id);
      if (this.chatId === null) return;

      this.chatRequests.add(forkJoin({
        chatInfo: this.api.apiService.getChatById(this.chatId),
        users: this.loadUsers()
      }).subscribe({
        next: ({chatInfo, users}) => {
          this.chat = chatInfo;
          this.users = users;
          this.usersMap = new Map(users.map(user => [user.id, user]));
        },
        error: () => console.error('Не удалось загрузить чат')
      }));
      if (this.authService.oidc) {
        this.chatRequests.add(this.wsService.events$.subscribe(event => {
          if ('chatId' in event && event.chatId !== this.chatId) return;
          this.loadLatest();
        }));
        this.loadLatest();
      } else {
        this.hasMore = true;
        this.loadMoreMessages();
      }
    }));

    if (this.authService.oidc) {
      this.subscriptions.add(this.authService.isAuthenticated$.subscribe(active => {
        if (!active) {
          this.chatRequests.unsubscribe();
          this.newMessage = '';
          this.messages$.next([]);
        }
      }));
      return;
    }
    this.subscriptions.add(this.messageService.newMessage$.subscribe(message => this.prepend(message)));
  }

  private prepend(message: MessageDTO) {
    const current = this.messages$.value;
    if (message.chatId === this.chatId && !current.some(item => item.id === message.id)) {
      this.messages$.next([message, ...current]);
    }
  }

  private loadLatest() {
    if (this.chatId === null) return;
    this.latest?.unsubscribe();
    this.latest = this.api.apiService.getMessagesBefore(this.chatId, undefined, pageSize).subscribe({
      next: page => this.replaceLatest(page),
      error: () => console.error('Не удалось обновить историю')
    });
    this.chatRequests.add(this.latest);
  }

  private replaceLatest(page: MessageDTO[]) {
    const current = this.messages$.value;
    const last = page.at(-1);
    // Keep older pages only if the new snapshot joins the loaded history without a gap.
    const overlap = page.length === pageSize ? current.findIndex(item => item.id === last?.id) : -1;
    if (overlap >= 0 && this.before) {
      this.messages$.next([...page, ...current.slice(overlap + 1)]);
    } else {
      this.older?.unsubscribe();
      this.before = last?.sentAt;
      this.hasMore = page.length === pageSize;
      this.messages$.next(page);
    }
  }

  ngOnDestroy() {
    this.subscriptions.unsubscribe();
    this.chatRequests.unsubscribe();
  }

  private appendPage(page: MessageDTO[]) {
    this.hasMore = page.length > 0;
    if (!this.hasMore) return;
    // The server orders pages newest first. Keep the original string including microseconds.
    this.before = page[page.length - 1].sentAt;
    const current = this.messages$.value;
    const seen = new Set(current.map(message => message.id));
    this.messages$.next([...current, ...page.filter(message => !seen.has(message.id))]);
  }

  loadMoreMessages() {
    if (this.chatId === null || this.loading || !this.hasMore) return;
    this.loading = true;
    this.older = this.api.apiService.getMessagesBefore(this.chatId, this.before)
      .pipe(finalize(() => this.loading = false))
      .subscribe({
        next: page => this.appendPage(page),
        error: () => console.error('Не удалось загрузить историю')
      });
    this.chatRequests.add(this.older);
  }

  private loadUsers() {
    if (this.chatId !== null) {
      return this.api.apiService.getUsersByChatId(this.chatId); // возвращаем Observable
    }
    return of([]);
  }

  sendMessage() {
    if (this.sending || this.chatId === null) return;
    if (!this.newMessage || this.newMessage.trim().length === 0) {
      this.showErrorHint = true;
      setTimeout(() => {
        this.showErrorHint = false;
      }, 100); // Подсветка пропадёт через 2 секунды
      return;
    }

    const chatId = this.chatId;
    const content = this.newMessage;
    if (!this.authService.oidc) {
      if (this.wsService.sendMessage({ chatId, senderId: this.curId, content })) this.newMessage = '';
      return;
    }

    this.sending = true;
    this.chatRequests.add(this.api.apiService.sendMessage(chatId, { content })
      .pipe(finalize(() => this.sending = false))
      .subscribe({
        next: message => {
          this.prepend(message);
          if (this.newMessage === content) this.newMessage = '';
          // A GET started before the commit could erase the confirmed message.
          if (this.latest && !this.latest.closed) this.loadLatest();
        },
        error: () => { /* The HTTP interceptor reports the failure. Keep the draft. */ }
      }));
  }

  onDeleteChat(event: Event) {
    
    event.stopPropagation();
    const dialogRef = this.dialog.open(ConfirmationDialogComponent, {
      data: {
        title: 'Удаление чата',
        message: 'Вы уверены, что хотите удалить этот чат?',
        confirmText: 'Удалить',
        cancelText: 'Отмена'
      }
    });
    
    dialogRef.afterClosed().subscribe(result => {
      if (result) {
        console.log("Delete Chat", this.chatId)
        if (this.chatId){
          this.api.apiService.deleteChat(this.chatId).subscribe({
            next: () => {
              if (this.chatId){
                this.chatService.deleteChat(this.chatId);
                this.router.navigate(['/']); 
              }
            }
          });
        }
      }
    });
  }

  openChatDetails(event: Event) {
    event.stopPropagation();
    const dialogRef = this.dialog.open(ChatDetailsDialogComponent, {
      data: { chat: this.chat, users: this.users }
    });

    dialogRef.afterClosed().subscribe(result => {
      if (result) {
        this.chat = { ...result };
      }
    });
  }

  openAddPerson(event: Event) {
    event.stopPropagation();
    const dialogRef = this.dialog.open(AddUsersDialogComponent, {
      data: { chat: this.chat }
    });

    dialogRef.afterClosed().subscribe(result => {
      if (result) {
        this.loadUsers();
      }
    });
  }

  setCurrentMessage(event: Event, message: MessageDTO) {
    event.stopPropagation();
    this.selectedMessage = message;
  }


  editMessage() {
    const dialogRef = this.dialog.open(EditMessageDialogComponent, {
      data: {
        message: this.selectedMessage,
        chat: this.chat
      },
      width: '50%'
    });

    dialogRef.afterClosed().subscribe((updatedMessage: MessageDTO) => {
      if (updatedMessage) {
        const messages = this.messages$.getValue(); 
        const index = messages.findIndex(msg => msg.id === updatedMessage.id);
  
        if (index !== -1) {
          messages[index] = updatedMessage;
          this.messages$.next([...messages]);
        }
      }
    });
  }
  
  deleteMessage() {
    const dialogRef = this.dialog.open(ConfirmationDialogComponent, {
      data: {
        title: 'Удаление сообщения',
        message: 'Вы уверены, что хотите удалить это сообщение?',
        confirmText: 'Удалить',
        cancelText: 'Отмена'
      }
    });

    dialogRef.afterClosed().subscribe(result => {
      if (result) {
        if (this.chatId && this.selectedMessage?.id){
          
          this.api.apiService.deleteMessage(this.chatId, this.selectedMessage.id).subscribe({
            next: () => {
              const messages = this.messages$.getValue();
              const updatedMessages = messages.filter(msg => msg.id !== this.selectedMessage?.id);
              this.messages$.next(updatedMessages);
              console.log(`Message with ID ${this.selectedMessage?.id} deleted.`);
            },
          });
        }
      }
    });
  }

  goToLink(url: string){
    window.open(url, "_blank");
}
}

