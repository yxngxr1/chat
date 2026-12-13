import { Component, OnInit } from '@angular/core';
import { MatToolbarModule } from '@angular/material/toolbar';
import { ThemeService } from '../../services/theme.service';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { CommonModule } from '@angular/common';
import { AuthService } from '../../services/auth.service';
import { Observable } from 'rxjs';
import { MatDialog } from '@angular/material/dialog';
import { ConfirmationDialogComponent } from '../confirmation-dialog/confirmation-dialog.component';
import { UserDetailsDialogComponent } from '../user-details-dialog/user-details-dialog.component';
import { MatButtonModule } from '@angular/material/button';
import { UserDTO } from '../../api';
import { HeaderStateService } from '../../services/header-state.service';
import { SidenavService } from '../../services/sidenav.service';


@Component({
  selector: 'app-header',
  standalone: true,
  imports: [
    MatToolbarModule,
    MatIconModule,
    MatMenuModule,
    CommonModule,
    MatButtonModule
  ],
  templateUrl: './header.component.html',
  styleUrl: './header.component.scss'
})
export class HeaderComponent implements OnInit {
  showSidebarButton = false;
  authenticated$!: Observable<boolean>;
  profile$!: Observable<UserDTO | null>;

  constructor(
    public themeService: ThemeService, 
    private authService: AuthService, 
    private dialog: MatDialog,
    private headerStateService: HeaderStateService,
    private sidenavService: SidenavService
  ) {}

  ngOnInit(): void {
    this.authenticated$ = this.authService.isAuthenticated$;
    this.profile$ = this.authService.currentUser$;

    // подписка на кнопку для выдвижения чатов
    this.headerStateService.showSidebarButton$.subscribe(show => {
      this.showSidebarButton = show;
    });
  }

  logout() {
    const dialogRef = this.dialog.open(ConfirmationDialogComponent, {
      data: {
        title: 'Выход',
        message: 'Вы уверены, что хотите выйти из аккаунта?',
        confirmText: 'Выйти',
        cancelText: 'Отмена'
      }
    });
    
    dialogRef.afterClosed().subscribe(result => {
      if (result) {
        this.authService.logout();
      }
    });
  }

  openProfileDialog(user: UserDTO) {
    const dialogRef = this.dialog.open(UserDetailsDialogComponent, {
      data: { user: user }
    });

    dialogRef.afterClosed().subscribe((profile: UserDTO) => {
      if (profile) {
        this.authService.setUser(profile);
      }
    });
  }

  openSidenav() {
    this.sidenavService.toggleSidenav(); 
  }
}
