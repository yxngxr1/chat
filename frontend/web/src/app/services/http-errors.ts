import { HttpContext, HttpContextToken, HttpErrorResponse } from '@angular/common/http';
import { environment } from '../../environment';

export const LOCAL_ERROR = new HttpContextToken<boolean>(() => false);

export function localErrorOptions() {
  return { context: new HttpContext().set(LOCAL_ERROR, true) };
}

export function chatPath(url: string): string | null {
  const base = new URL(environment.apiUrl || '/', document.baseURI);
  const target = new URL(url, document.baseURI);
  const prefix = base.pathname.replace(/\/$/, '');
  return target.origin === base.origin && target.pathname.startsWith(prefix + '/api/')
    ? target.pathname.slice(prefix.length) : null;
}

const problems = {
  invalid_request: [400, 'Проверьте введённые данные.'],
  authentication_required: [401, 'Войдите в аккаунт заново.'],
  invalid_credentials: [403, 'Неверное имя пользователя или пароль.'],
  access_denied: [403, 'Нет доступа к этой операции.'],
  not_found: [404, 'Запрошенный ресурс не найден.'],
  client_message_id_conflict: [409, 'Этот идентификатор уже использован для другого сообщения.'],
  resync_required: [410, 'Историю чата нужно обновить.'],
  internal_error: [500, 'Ошибка сервера. Попробуйте позже.']
} as const;

const fallback = new Map<number, string>([
  [0, 'Нет связи с сервером. Проверьте подключение к сети.'],
  [400, 'Некорректный запрос.'],
  [401, 'Не удалось подтвердить вход. Попробуйте войти заново.'],
  [403, 'Запрос отклонён. Проверьте права доступа или войдите заново.'],
  [404, 'Ресурс не найден.'],
  [500, 'Ошибка сервера. Попробуйте позже.'],
  [503, 'Сервис временно недоступен.']
]);

type Code = keyof typeof problems;

export function httpError(error: HttpErrorResponse, fromChat = true): { code?: Code, message: string } {
  const body = error.error;
  const mime = error.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
  if (fromChat && mime === 'application/problem+json' && body && typeof body === 'object'
      && !Array.isArray(body) && typeof body.code === 'string' && Object.hasOwn(problems, body.code)
      && typeof body.title === 'string' && body.title.trim() && body.type === '/problems/' + body.code) {
    const code = body.code as Code;
    const [status, message] = problems[code];
    if (error.status === status && body.status === status) return { code, message };
  }
  return { message: fallback.get(error.status) ?? 'Не удалось выполнить запрос. Попробуйте позже.' };
}
