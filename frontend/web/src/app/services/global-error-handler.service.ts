import { ErrorHandler, Injectable, Injector } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { HttpErrorResponse } from '@angular/common/http';

@Injectable()
export class GlobalErrorHandler implements ErrorHandler {
  constructor(private injector: Injector) {}

  handleError(error: unknown): void {
    // The HTTP interceptor has already selected inline feedback or a snackbar.
    if (error instanceof HttpErrorResponse) return;
    this.injector.get(MatSnackBar).open('Произошла ошибка в приложении', 'Закрыть', {
      duration: 3000, verticalPosition: 'top'
    });
  }
}
