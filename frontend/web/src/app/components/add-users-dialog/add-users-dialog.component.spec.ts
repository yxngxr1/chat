import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { AddUsersDialogComponent } from './add-users-dialog.component';

describe('AddUsersDialogComponent', () => {
  let component: AddUsersDialogComponent;
  let fixture: ComponentFixture<AddUsersDialogComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AddUsersDialogComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        {provide: MatDialogRef, useValue: {close: jasmine.createSpy()}},
        {provide: MAT_DIALOG_DATA, useValue: {chat: {id: 1}}}
      ]
    })
    .compileComponents();

    fixture = TestBed.createComponent(AddUsersDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
