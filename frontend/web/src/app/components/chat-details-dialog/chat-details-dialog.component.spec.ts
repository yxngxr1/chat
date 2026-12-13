import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { ChatDetailsDialogComponent } from './chat-details-dialog.component';

describe('ChatDetailsDialogComponent', () => {
  let component: ChatDetailsDialogComponent;
  let fixture: ComponentFixture<ChatDetailsDialogComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ChatDetailsDialogComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        {provide: MatDialogRef, useValue: {close: jasmine.createSpy()}},
        {provide: MAT_DIALOG_DATA, useValue: {chat: {id: 1, name: 'chat'}, users: []}}
      ]
    })
    .compileComponents();

    fixture = TestBed.createComponent(ChatDetailsDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
