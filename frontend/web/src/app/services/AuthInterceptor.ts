import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { StorageService } from './storage.service';
import { chatPath } from './http-errors';

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const path = chatPath(request.url);
  if (!path) return next(request);

  const token = inject(StorageService).getItem('accessToken');
  const publicPost = request.method === 'POST' && (path === '/api/auth/access_token' || path === '/api/users');
  let headers = request.headers.set('Accept', 'application/json, application/problem+json');
  if (token && !publicPost && !headers.has('Authorization')) {
    headers = headers.set('Authorization', 'Bearer ' + token);
  }
  return next(request.clone({ headers }));
};
