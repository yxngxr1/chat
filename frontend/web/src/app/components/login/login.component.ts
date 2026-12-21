import { httpError, localErrorOptions } from '../../services/http-errors';
import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatTabsModule } from '@angular/material/tabs';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { AuthService } from '../../services/auth.service';
import { LoginRequest, UserCreateRequest } from '../../api';
import { ApiService } from '../../services/api.service';

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [
    CommonModule,
    FormsModule,
    RouterLink,
    MatCardModule,
    MatTabsModule,
    MatInputModule,
    MatButtonModule
  ],
  templateUrl: './login.component.html',
  styleUrl: './login.component.scss'
})
export class LoginComponent {
  loginRequest: LoginRequest = { username: '', password: '' };
  registrationRequest: UserCreateRequest = { username: '', email: '', password: ''};

  loginError: string = '';
  registrationError: string = '';

  constructor(
    readonly authService: AuthService,
    private api: ApiService
  ) {}

  onLoginSubmit() {
    this.api.apiService.login(this.loginRequest, 'body', false, localErrorOptions()).subscribe({
      next: (response) => {
        this.authService.login(response);
      },
      error: (error) => {
        this.loginError = httpError(error).message;
      }
    });
  }

  onRegisterSubmit() {
    this.api.apiService.createUser(this.registrationRequest, 'body', false, localErrorOptions()).subscribe({
      next: (response) => {
        this.authService.login(response);
      },
      error: (error) => {
        this.registrationError = httpError(error).message;
      }
    });
  }
}
