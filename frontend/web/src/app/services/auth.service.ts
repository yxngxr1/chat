import { Injectable, OnDestroy, Optional } from '@angular/core';
import { BehaviorSubject, catchError, distinctUntilChanged, EMPTY, fromEvent, map, of, skip, Subscription, switchMap } from 'rxjs';
import { Router } from '@angular/router';
import { StorageService } from './storage.service';
import { ApiService } from './api.service';
import { LoginResponse, UserDTO } from '../api';
import { OidcSession } from './oidc-session';

@Injectable({ providedIn: 'root' })
export class AuthService implements OnDestroy {
  private readonly tokens: BehaviorSubject<string | null>;
  private readonly profile = new BehaviorSubject<UserDTO | null>(null);
  private readonly subscriptions = new Subscription();
  private expiry?: ReturnType<typeof setTimeout>;
  readonly currentUser$ = this.profile.asObservable();
  readonly accessToken$;
  readonly isAuthenticated$;

  constructor(
    private router: Router, private storage: StorageService, private api: ApiService,
    @Optional() readonly oidc?: OidcSession
  ) {
    this.tokens = oidc ? oidc.tokens : new BehaviorSubject(this.getAccessToken());
    this.accessToken$ = this.tokens.asObservable();
    this.isAuthenticated$ = this.tokens.pipe(map(Boolean), distinctUntilChanged());
    if (oidc) {
      this.subscriptions.add(this.isAuthenticated$.pipe(skip(1)).subscribe(active => {
        if (!active) {
          this.profile.next(null);
          void this.router.navigate(['/login'], { replaceUrl: true });
        }
      }));
      return;
    }
    this.subscriptions.add(this.tokens.pipe(
      switchMap(token => {
        this.scheduleExpiry(token);
        return token ? api.apiService.getMe().pipe(catchError(() => EMPTY)) : EMPTY;
      })
    ).subscribe(user => {
      if (this.tokens.value === this.getAccessToken()) this.profile.next(user);
    }));
    this.subscriptions.add(fromEvent<StorageEvent>(window, 'storage').subscribe(event => {
      if (event.key !== 'accessToken' && event.key !== null) return;
      const previous = this.tokens.value;
      const current = this.getAccessToken();
      if (previous === current) return;
      const changed = this.userId(previous) !== this.userId(current);
      if (changed) this.profile.next(null);
      this.tokens.next(current);
      if (!current) void this.router.navigate(['/login']);
      else if (changed) window.location.replace('/');
    }));
  }

  get ready(): boolean {
    return !!this.getAccessToken() && (!this.oidc || !!this.profile.value);
  }

  ensureProfile() {
    if (!this.oidc || this.ready || !this.getAccessToken()) return of(this.ready);
    return this.api.apiService.getMe().pipe(
      map(user => {
        if (!this.getAccessToken() || !Number.isSafeInteger(user.id) || user.id <= 0) return false;
        this.profile.next(user);
        return true;
      }),
      catchError(() => of(false))
    );
  }

  ngOnDestroy(): void {
    clearTimeout(this.expiry);
    this.subscriptions.unsubscribe();
  }

  login(jwt: LoginResponse): void {
    if (this.oidc) return;
    this.profile.next(null);
    this.replaceTokens(jwt);
    void this.router.navigate(['/']);
  }

  acceptProfileUpdate(original: string, jwt: LoginResponse, user: UserDTO): void {
    if (this.oidc) return;
    if (!this.matches(original, user.id) || this.userId(jwt.accessToken) !== user.id) return;
    this.profile.next(user);
    this.replaceTokens(jwt);
  }

  matches(original: string | null, id: number | undefined): original is string {
    return !!original && original === this.tokens.value && original === this.getAccessToken()
      && this.userId(original) === id && this.valid(original);
  }

  logout(): void {
    if (this.oidc) {
      void this.oidc.end(true);
      return;
    }
    this.storage.removeItem('refreshToken');
    this.storage.removeItem('accessToken');
    this.tokens.next(null);
    this.profile.next(null);
    void this.router.navigate(['/login']);
  }

  getAccessToken(): string | null {
    return this.oidc ? this.oidc.tokens.value : this.storage.getItem('accessToken');
  }

  private replaceTokens(jwt: LoginResponse): void {
    this.storage.setItem('refreshToken', jwt.refreshToken);
    this.storage.setItem('accessToken', jwt.accessToken);
    this.tokens.next(jwt.accessToken);
  }

  getUserId(): number {
    const id = this.userId(this.getAccessToken());
    if (!id) {
      this.logout();
      throw new Error('Missing user ID');
    }
    return id;
  }

  private userId(token: string | null): number | undefined {
    return this.oidc ? this.profile.value?.id : this.decode(token)?.id;
  }

  private valid(token: string): boolean {
    if (this.oidc) return this.oidc.valid();
    const exp = this.decode(token)?.exp;
    return !!exp && exp * 1000 > Date.now();
  }

  private scheduleExpiry(token: string | null): void {
    clearTimeout(this.expiry);
    const exp = this.decode(token)?.exp;
    if (!token || !exp) return;
    this.expiry = setTimeout(() => {
      if (this.getAccessToken() !== token) return;
      if (this.valid(token)) this.scheduleExpiry(token);
      else this.logout();
    }, Math.min(2147483647, Math.max(0, exp * 1000 - Date.now())));
  }

  private decode(token: string | null): { id: number, exp: number } | null {
    if (!token) return null;
    try {
      return JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
    } catch {
      return null;
    }
  }
}
