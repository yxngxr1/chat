import { CommonModule } from '@angular/common';
import { Component, Inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatInputModule } from '@angular/material/input';
import { ChatDTO, MessageDTO, MessageUpdateRequest } from '../../api';
import { ApiService } from '../../services/api.service';
import { MatFormFieldModule } from '@angular/material/form-field';

@Component({
  selector: 'app-edit-message-dialog',
  imports: [
    MatDialogModule,
    MatInputModule,
    MatButtonModule,
    CommonModule,
    FormsModule,
    MatFormFieldModule,
  ],
  templateUrl: './edit-message-dialog.component.html',
  styleUrl: './edit-message-dialog.component.scss'
})
export class EditMessageDialogComponent {
  message: MessageDTO;
  readonly maxLength = 10_000;

  constructor(
    public dialogRef: MatDialogRef<EditMessageDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: { message: MessageDTO, chat: ChatDTO },
    private api: ApiService,
  ) {
    this.message = { ...data.message };
  }

  get validationError(): string {
    const content = this.message.content;
    if (!content?.trim()) return 'Введите текст сообщения';
    if (content.length > this.maxLength) return 'Сообщение слишком длинное';
    return '';
  }

  saveChanges() {
    if (this.validationError) return;

    const request: MessageUpdateRequest = { content: this.message.content };
    this.api.apiService.updateMessage(this.data.chat.id, this.message.id, request).subscribe({
      next: updated => this.dialogRef.close(updated)
    });
  }
}
