import { Component } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { RouterOutlet } from '@angular/router';
import { MatToolbarModule } from '@angular/material/toolbar'
import { HeaderComponent } from './components/header/header.component';
import { AuthService } from './services/auth.service';


@Component({
  selector: 'app-root',
  standalone: true,
  imports: [
    RouterOutlet,
    MatToolbarModule,
    HeaderComponent,
],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss'
})
export class AppComponent {
  title = 'chat-web';

  constructor(auth: AuthService, dialogs: MatDialog, notifications: MatSnackBar) {
    // Material overlays live outside the router outlet and can contain private data.
    auth.isAuthenticated$.pipe(takeUntilDestroyed()).subscribe(active => {
      if (!active) {
        dialogs.closeAll();
        notifications.dismiss();
      }
    });
  }
}
