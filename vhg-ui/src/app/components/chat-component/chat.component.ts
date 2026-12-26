import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { AuthSession } from '../../auth-session';

interface ChatSource {
  documentId: string;
  filename: string;
  chunkIndex: number;
  excerpt: string;
  relevance: number;
}

interface ChatResponse {
  answer: string;
  sources: ChatSource[] | null;
}

interface ChatMessage {
  id: number;
  kind: 'user' | 'assistant';
  text: string;
  sources: ChatSource[];
}

@Component({
  selector: 'app-chat',
  imports: [FormsModule],
  templateUrl: './chat.component.html',
  styleUrl: './chat.component.scss',
})
export class Chat {
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);
  private readonly destroyRef = inject(DestroyRef);
  private requestGeneration = 0;
  private lastTenantId = '';

  protected readonly activeTenantId = computed(() => {
    const state = this.session.state();
    if (state.status !== 'authenticated') return '';
    if (state.user.activeTenantId) return state.user.activeTenantId;
    const active = state.user.memberships.filter((membership) => membership.status === 'ACTIVE');
    return active.length === 1 ? active[0].tenantId : '';
  });
  protected readonly draft = signal('');
  protected readonly messages = signal<ChatMessage[]>([]);
  protected readonly sending = signal(false);
  protected readonly error = signal('');
  protected readonly canSend = computed(() =>
    !!this.activeTenantId() && !!this.draft().trim() && this.draft().length <= 4000 && !this.sending(),
  );

  constructor() {
    effect(() => {
      const tenantId = this.activeTenantId();
      if (tenantId === this.lastTenantId) return;
      if (this.lastTenantId) {
        console.info('Chat thread cleared after tenant switch', { previousTenantId: this.lastTenantId, tenantId: tenantId || 'unselected' });
      }
      this.lastTenantId = tenantId;
      this.requestGeneration++;
      this.messages.set([]);
      this.error.set('');
      this.sending.set(false);
    });
    this.destroyRef.onDestroy(() => this.requestGeneration++);
  }

  protected async sendMessage(): Promise<void> {
    const message = this.draft().trim();
    const tenantId = this.activeTenantId();
    if (!message || message.length > 4000 || this.sending()) return;
    if (!tenantId) {
      this.error.set('Choose an organization in the top bar before starting a chat.');
      return;
    }

    const generation = ++this.requestGeneration;
    this.messages.update((messages) => [...messages, {
      id: generation * 2, kind: 'user', text: message, sources: [],
    }]);
    this.draft.set('');
    this.error.set('');
    this.sending.set(true);
    console.info('Chat request started', { tenantId, messageCharacters: message.length });
    try {
      const response = await firstValueFrom(
        this.http.post<ChatResponse>('/api/v1/rag/chat', { message }),
      );
      if (generation !== this.requestGeneration || tenantId !== this.activeTenantId()) return;
      const sources = response.sources ?? [];
      this.messages.update((messages) => [...messages, {
        id: generation * 2 + 1, kind: 'assistant', text: response.answer, sources,
      }]);
      console.info('Chat response received', { tenantId, sourceCount: sources.length });
    } catch (error: unknown) {
      if (generation !== this.requestGeneration || tenantId !== this.activeTenantId()) return;
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      console.warn('Chat request failed', { tenantId, status });
      this.error.set(this.errorMessage(error));
      if (error instanceof HttpErrorResponse && error.status === 401) void this.session.restore();
    } finally {
      if (generation === this.requestGeneration) this.sending.set(false);
    }
  }

  private errorMessage(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'We could not get an answer. Please try again.';
    if (error.status === 400) return 'Your message must contain between 1 and 4,000 characters.';
    if (error.status === 401) return 'Your session may have expired. Sign in again to continue.';
    if (error.status === 403) return 'You do not have access to chat in this organization.';
    if (error.status === 429) return 'Chat is busy right now. Please wait a moment and try again.';
    if (error.status === 503) return 'Chat is temporarily unavailable. Please try again shortly.';
    return 'We could not get an answer. Please try again.';
  }
}
