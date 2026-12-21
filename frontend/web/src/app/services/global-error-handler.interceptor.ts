import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject, Injector } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { tap } from 'rxjs';
import { AuthService } from './auth.service';
import { StorageService } from './storage.service';
import { OidcSession } from './oidc-session';
import { chatPath, httpError, LOCAL_ERROR } from './http-errors';

export const errorHandlerInterceptor: HttpInterceptorFn = (request, next) => {
  const injector = inject(Injector);
  const fromChat = chatPath(request.url) !== null;
  const authorization = request.headers.get('Authorization');

  return next(request).pipe(tap({
    error: (error: unknown) => {
      if (!(error instanceof HttpErrorResponse)) return;
      const { code, message } = httpError(error, fromChat);
      if (fromChat && authorization) {
        const oidc = injector.get(OidcSession, null);
        const current = oidc ? oidc.tokens.value : injector.get(StorageService).getItem('accessToken');
        if (!current || authorization !== 'Bearer ' + current) return;
        // AuthService itself can start getMe during construction.
        if (code === 'authentication_required') {
          if (oidc) void oidc.end();
          else injector.get(AuthService).logout();
        }
      }
      if (!request.context.get(LOCAL_ERROR)) {
        injector.get(MatSnackBar).open(message, 'Закрыть', { duration: 3000, verticalPosition: 'top' });
      }
    }
  }));
};
