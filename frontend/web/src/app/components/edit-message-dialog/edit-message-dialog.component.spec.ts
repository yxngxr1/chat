import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';
import { ApiService } from '../../services/api.service';
import { EditMessageDialogComponent } from './edit-message-dialog.component';

describe('EditMessageDialogComponent', () => {
  let fixture: ComponentFixture<EditMessageDialogComponent>;
  let updateMessage: jasmine.Spy;
  let save: HTMLButtonElement;

  beforeEach(async () => {
    updateMessage = jasmine.createSpy().and.returnValue(of({ id: 42 }));
    await TestBed.configureTestingModule({
      imports: [EditMessageDialogComponent],
      providers: [
        provideNoopAnimations(),
        { provide: MAT_DIALOG_DATA, useValue: { chat: { id: 7 }, message: { id: 42, content: 'first' } } },
        { provide: MatDialogRef, useValue: { close: jasmine.createSpy() } },
        { provide: ApiService, useValue: { apiService: { updateMessage } } }
      ]
    }).compileComponents();
    fixture = TestBed.createComponent(EditMessageDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    save = fixture.nativeElement.querySelector('button');
  });

  function enter(content: string) {
    const input: HTMLTextAreaElement = fixture.nativeElement.querySelector('textarea');
    input.value = content;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('blocks empty, blank and oversized edits', () => {
    for (const text of ['', ' \t\n', '\u00a0', '😀'.repeat(5000) + 'x']) {
      enter(text);
      expect(save.disabled).toBeTrue();
      fixture.componentInstance.saveChanges();
    }
    expect(updateMessage).not.toHaveBeenCalled();
  });

  it('sends exactly 10 000 UTF-16 units with surrounding spaces intact', () => {
    const content = ' ' + '😀'.repeat(4999) + ' ';
    enter(content);
    expect(save.disabled).toBeFalse();
    save.click();
    expect(updateMessage).toHaveBeenCalledOnceWith(7, 42, { content });
  });
});
