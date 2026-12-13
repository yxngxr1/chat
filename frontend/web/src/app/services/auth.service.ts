import { Injectable } from "@angular/core";
import { Observable, BehaviorSubject, catchError, EMPTY, switchMap } from 'rxjs';
import { Router } from '@angular/router';
import { StorageService } from "./storage.service";
import { ApiService } from "./api.service";
import { LoginResponse, UserDTO } from "../api";

@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private isAuthenticatedSubject: BehaviorSubject<boolean>;
  isAuthenticated$: Observable<boolean>;

  private currentUserSubject = new BehaviorSubject<UserDTO | null>(null);
  currentUser$ = this.currentUserSubject.asObservable();
  
  constructor(
    private router: Router,
    private storage: StorageService,
    private api: ApiService
  ) {
    this.isAuthenticatedSubject = new BehaviorSubject<boolean>(this.hasToken());
    this.isAuthenticated$ = this.isAuthenticatedSubject.asObservable();

    this.isAuthenticated$.pipe(
      switchMap(active => active
        ? this.api.apiService.getMe().pipe(catchError(() => EMPTY))
        : EMPTY)
    ).subscribe(user => this.currentUserSubject.next(user));
  }

  login(jwt: LoginResponse): void {
    this.currentUserSubject.next(null);
    this.setTokens(jwt.accessToken, jwt.refreshToken);
    this.isAuthenticatedSubject.next(true);
    this.router.navigate(['/']);
  }

  logout(): void {
    this.clearTokens();
    this.isAuthenticatedSubject.next(false);
    this.currentUserSubject.next(null);
    this.router.navigate(['/login']);
  }

  getAccessToken(): string | null {
    return this.storage.getItem('accessToken');
  }

  getRefreshToken(): string | null {
    return this.storage.getItem('refreshToken');
  }

  private setTokens(accessToken: string, refreshToken: string): void {
    this.storage.setItem('accessToken', accessToken);
    this.storage.setItem('refreshToken', refreshToken);
  }
  
  private clearTokens(): void {
    this.storage.removeItem('accessToken');
    this.storage.removeItem('refreshToken');
  }

  private hasToken(): boolean {
    return !!this.getAccessToken();
  }

  isLoggedIn(): boolean {
    return this.hasToken();
  }

  getUserId(): number {
    const token = this.getAccessToken();
    if (!token) {
      this.logout();
      throw new Error('Missing token');
    }

    const decoded = this.decodeToken(token);
    if (!decoded?.id) {
      this.logout();
      throw new Error('Missing user ID');
    }

    return decoded.id;
  }

  setUser(user: UserDTO): void {
    this.currentUserSubject.next(user);
  }

  private decodeToken(token: string): any {
    try {
      const payload = token.split('.')[1]; // Берем payload (вторая часть токена)
      const decodedPayload = atob(payload); // Декодируем из base64
      return JSON.parse(decodedPayload); // Преобразуем в объект
    } catch (e) {
      return null;
    }
  }
}