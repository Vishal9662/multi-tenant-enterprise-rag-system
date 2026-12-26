import { HttpClient, HttpErrorResponse, HttpEventType, HttpResponse } from '@angular/common/http';
import { CommonModule, DatePipe } from '@angular/common';
import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';
import { AuthSession } from '../../auth-session';
import { DocumentUploadPanel } from '../document-upload-panel-component/document-upload-panel.component';

interface DocumentDetails {
  documentId: string;
  filename: string;
  contentType: string;
  sizeBytes: number;
  status: string;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}

interface IngestionResponse {
  documentId: string;
  filename: string;
  sizeBytes: number;
  status: string;
}

type DocumentFilter = 'ALL' | 'IN_PROGRESS' | 'READY' | 'FAILED';

const ACTIVE_STATUSES = new Set(['PENDING', 'UPLOADING', 'STORED', 'PROCESSING', 'DELETE_PENDING']);

@Component({
  selector: 'app-document-library',
  imports: [CommonModule, DatePipe, DocumentUploadPanel],
  templateUrl: './document-library.component.html',
  styleUrl: './document-library.component.scss',
})
export class DocumentLibrary {
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);
  private readonly destroyRef = inject(DestroyRef);
  private pollTimer?: number;
  private loadInFlight = false;

  protected readonly documents = signal<DocumentDetails[]>([]);
  protected readonly loading = signal(true);
  protected readonly pageError = signal('');
  protected readonly uploadError = signal('');
  protected readonly announcement = signal('');
  protected readonly selectedFile = signal<File | null>(null);
  protected readonly selectedRoles = signal<Set<string>>(new Set());
  protected readonly uploading = signal(false);
  protected readonly uploadProgress = signal<number | null>(null);
  protected readonly deletingId = signal('');
  protected readonly filter = signal<DocumentFilter>('ALL');
  protected readonly search = signal('');
  protected readonly filteredDocuments = computed(() => {
    const query = this.search().trim().toLocaleLowerCase();
    return this.documents().filter((document) => {
      const matchesQuery = !query || document.filename.toLocaleLowerCase().includes(query);
      const matchesFilter = this.filter() === 'ALL'
        || (this.filter() === 'IN_PROGRESS' && ACTIVE_STATUSES.has(document.status))
        || document.status === this.filter();
      return matchesQuery && matchesFilter;
    });
  });
  protected readonly tenantSelected = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated' && !!state.user.activeTenantId;
  });
  protected readonly availableRoles = computed(() => {
    const state = this.session.state();
    if (state.status !== 'authenticated' || !state.user.activeTenantId) return [];
    return [...new Set(state.user.activeTenantRoles)].sort();
  });
  protected readonly tenantId = computed(() => {
    const state = this.session.state();
    if (state.status !== 'authenticated') return 'unresolved';
    return state.user.activeTenantId ?? 'unresolved';
  });

  constructor() {
    effect(() => {
      const tenantId = this.tenantId();
      untracked(() => {
        this.documents.set([]);
        this.selectedRoles.set(new Set());
        this.pageError.set('');
        this.uploadError.set('');
        this.announcement.set('');
        this.deletingId.set('');
        if (tenantId === 'unresolved') {
          this.loading.set(false);
        } else {
          this.loadDocuments();
        }
      });
    });
    this.destroyRef.onDestroy(() => window.clearTimeout(this.pollTimer));
  }

  protected loadDocuments(): void {
    if (this.loadInFlight) return;
    const tenantId = this.tenantId();
    if (tenantId === 'unresolved') {
      this.loading.set(false);
      this.documents.set([]);
      return;
    }
    this.loadInFlight = true;
    this.loading.set(this.documents().length === 0);
    this.pageError.set('');
    console.info('Document list request started', { tenantId });
    this.http.get<DocumentDetails[]>('/api/v1/rag/documents')
      .pipe(finalize(() => {
        this.loading.set(false);
        this.loadInFlight = false;
      }), takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (documents) => {
          if (tenantId !== this.tenantId()) return;
          this.documents.set(documents);
          console.info('Document list request completed', { tenantId, count: documents.length });
          this.schedulePolling();
        },
        error: (error: unknown) => {
          if (tenantId !== this.tenantId()) return;
          console.warn('Document list request failed', { tenantId, status: this.httpStatus(error) });
          this.pageError.set(this.errorMessage(error, 'We could not load your documents.'));
          if (error instanceof HttpErrorResponse && error.status === 401) void this.session.restore();
        },
      });
  }

  protected chooseFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.selectedFile.set(input.files?.item(0) ?? null);
    this.uploadError.set('');
    this.announcement.set('');
  }

  protected toggleRole(role: string, checked: boolean): void {
    this.selectedRoles.update((current) => {
      const next = new Set(current);
      checked ? next.add(role) : next.delete(role);
      return next;
    });
  }

  protected uploadDocument(): void {
    const file = this.selectedFile();
    if (!file || this.uploading()) return;
    if (!this.tenantSelected()) {
      this.uploadError.set('Choose an organization in the top bar before uploading.');
      return;
    }
    if (this.selectedRoles().size === 0) {
      this.uploadError.set('Choose at least one audience role for this document.');
      return;
    }

    const body = new FormData();
    body.append('file', file, file.name);
    for (const role of this.selectedRoles()) body.append('audienceRoles', role);
    this.uploading.set(true);
    // Keep progress indeterminate until the selected browser HTTP backend reports byte progress.
    this.uploadProgress.set(null);
    this.uploadError.set('');
    this.announcement.set('');
    console.info('Document upload started', {
      tenantId: this.tenantId(), sizeBytes: file.size, audienceRoleCount: this.selectedRoles().size,
    });
    this.http.post<IngestionResponse>('/api/v1/rag/documents', body, {
      observe: 'events',
      reportProgress: true,
      withCredentials: true,
    }).pipe(
      finalize(() => {
        this.uploading.set(false);
        this.uploadProgress.set(null);
      }),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: (event) => {
        if (event.type === HttpEventType.UploadProgress) {
          this.uploadProgress.set(event.total ? Math.round((event.loaded / event.total) * 100) : null);
        } else if (event instanceof HttpResponse) {
          console.info('Document upload accepted', {
            tenantId: this.tenantId(), documentId: event.body?.documentId ?? 'unavailable',
            status: event.status,
          });
          this.announcement.set('Upload received. Processing status will update automatically.');
          this.selectedFile.set(null);
          this.selectedRoles.set(new Set());
          const picker = document.getElementById('document-file') as HTMLInputElement | null;
          if (picker) picker.value = '';
          this.loadDocuments();
        }
      },
      error: (error: unknown) => {
        console.warn('Document upload failed', { tenantId: this.tenantId(), status: this.httpStatus(error) });
        this.uploadError.set(this.errorMessage(error, 'The document could not be uploaded.'));
        if (error instanceof HttpErrorResponse && error.status === 401) void this.session.restore();
      },
    });
  }

  protected requestDelete(document: DocumentDetails): void {
    if (this.deletingId().startsWith('deleting:')) return;
    if (this.deletingId() === document.documentId) {
      this.deleteDocument(document);
    } else {
      this.deletingId.set(document.documentId);
    }
  }

  protected cancelDelete(): void {
    this.deletingId.set('');
  }

  protected trackDocument(_index: number, document: DocumentDetails): string {
    return document.documentId;
  }

  protected formatStatus(status: string): string {
    const names: Record<string, string> = {
      PENDING: 'Queued', UPLOADING: 'Uploading', STORED: 'Stored', PROCESSING: 'Processing',
      READY: 'Ready', FAILED: 'Failed', DELETE_PENDING: 'Removal pending', DELETED: 'Removed',
    };
    return names[status] ?? status.replaceAll('_', ' ').toLocaleLowerCase();
  }

  protected formatFailure(reason: string | null): string {
    if (!reason) return '';
    return reason.replaceAll('_', ' ').toLocaleLowerCase();
  }

  protected formatBytes(sizeBytes: number): string {
    if (sizeBytes < 1024) return `${sizeBytes} B`;
    const units = ['KB', 'MB', 'GB', 'TB'];
    let size = sizeBytes / 1024;
    let unit = 0;
    while (size >= 1024 && unit < units.length - 1) {
      size /= 1024;
      unit++;
    }
    return `${size.toLocaleString(undefined, { maximumFractionDigits: 1 })} ${units[unit]}`;
  }

  protected isInProgress(status: string): boolean {
    return ACTIVE_STATUSES.has(status);
  }

  private deleteDocument(document: DocumentDetails): void {
    const documentId = document.documentId;
    this.pageError.set('');
    this.deletingId.set(`deleting:${documentId}`);
    console.info('Document removal started', { tenantId: this.tenantId(), documentId });
    this.http.delete<IngestionResponse>(`/api/v1/rag/documents/${encodeURIComponent(documentId)}`)
      .pipe(finalize(() => this.deletingId.set('')), takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          console.info('Document removal completed', { tenantId: this.tenantId(), documentId });
          this.announcement.set(`${document.filename} was removed.`);
          this.loadDocuments();
        },
        error: (error: unknown) => {
          console.warn('Document removal failed', { tenantId: this.tenantId(), documentId, status: this.httpStatus(error) });
          this.pageError.set(this.errorMessage(error, 'The document could not be removed.'));
          if (error instanceof HttpErrorResponse && error.status === 401) void this.session.restore();
        },
      });
  }

  private schedulePolling(): void {
    window.clearTimeout(this.pollTimer);
    if (this.documents().some((document) => ACTIVE_STATUSES.has(document.status))) {
      this.pollTimer = window.setTimeout(() => this.loadDocuments(), 5000);
    }
  }

  private errorMessage(error: unknown, fallback: string): string {
    if (!(error instanceof HttpErrorResponse)) return fallback;
    if (error.status === 409) return 'This file is already in your organization’s knowledge base. Choose a different file.';
    if (error.status === 413) return 'This file is larger than the upload limit. Choose a smaller file.';
    if (error.status === 403) return 'Your account does not have permission to complete this action.';
    if (error.status === 0 || error.status >= 500) return 'The service is temporarily unavailable. Please try again.';
    const detail = error.error?.detail;
    return typeof detail === 'string' && detail.trim() ? detail : fallback;
  }

  private httpStatus(error: unknown): number | null {
    return error instanceof HttpErrorResponse ? error.status : null;
  }
}
