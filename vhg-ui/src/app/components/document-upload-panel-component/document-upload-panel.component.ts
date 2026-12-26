import { Component, input, output } from '@angular/core';
import { DecimalPipe } from '@angular/common';

@Component({
  selector: 'app-document-upload-panel',
  imports: [DecimalPipe],
  templateUrl: './document-upload-panel.component.html',
  styleUrl: './document-upload-panel.component.scss',
})
export class DocumentUploadPanel {
  readonly availableRoles = input.required<string[]>();
  readonly tenantSelected = input.required<boolean>();
  readonly selectedFile = input<File | null>(null);
  readonly selectedRoles = input.required<Set<string>>();
  readonly uploading = input(false);
  readonly uploadProgress = input<number | null>(null);
  readonly uploadError = input('');
  readonly fileSelected = output<Event>();
  readonly roleToggled = output<{ role: string; checked: boolean }>();
  readonly uploadRequested = output<void>();

  protected onRoleChange(role: string, event: Event): void {
    this.roleToggled.emit({ role, checked: (event.target as HTMLInputElement).checked });
  }
}
