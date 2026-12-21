import { HttpContext } from '@angular/common/http';
import { ORIGINAL_SESSION } from '../../services/AuthInterceptor';
import { CommonModule, DatePipe } from '@angular/common';
import { Component, Inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatRipple } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatListModule } from '@angular/material/list';
import { UserDTO, UserUpdateRequest } from '../../api';
import { ApiService } from '../../services/api.service';
import { AuthService } from '../../services/auth.service';

@Component({
  selector: 'app-user-details-dialog',
  imports: [
    MatDialogModule,
    MatFormFieldModule,
    FormsModule,
    DatePipe,
    MatButtonModule,
    MatInputModule,
    CommonModule,
    FormsModule,
    MatIconModule,
    MatListModule
  ],
  templateUrl: './user-details-dialog.component.html',
  styleUrl: './user-details-dialog.component.scss'
})
export class UserDetailsDialogComponent {
  user: UserDTO;
  private readonly original: string | null;
  password: string = '';
  isEditing = false;
  isSaving = false;

  constructor(
    public dialogRef: MatDialogRef<UserDetailsDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: { user: UserDTO },
    private api: ApiService,
    readonly authService: AuthService
  ) {
    this.user = { ...data.user };
    this.original = authService.getAccessToken();
  }

  toggleEditing() {
    this.isEditing = !this.isEditing;
  }

  saveChanges() {
    if (this.authService.oidc || !this.isEditing || this.isSaving) return;
    const token = this.original;
    const user = { ...this.user };
    if (!this.authService.matches(token, user.id)) {
      this.dialogRef.close();
      return;
    }
    const update: UserUpdateRequest = {
      username: user.username,
      email: user.email,
      ...(this.password ? { password: this.password } : {})
    };
    this.isSaving = true;
    const context = new HttpContext().set(ORIGINAL_SESSION, token);
    this.api.apiService.updateUser(update, 'body', false, { context }).subscribe({
      next: jwt => {
        this.authService.acceptProfileUpdate(token, jwt, user);
        this.dialogRef.close();
      },
      error: () => this.isSaving = false
    });
  }
}
