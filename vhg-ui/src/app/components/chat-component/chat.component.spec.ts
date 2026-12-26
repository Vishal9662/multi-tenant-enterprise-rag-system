import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Chat } from './chat.component';
import { AuthSession, SessionState } from '../../auth-session';

describe('Chat', () => {
  let http: HttpTestingController;
  let sessionState: ReturnType<typeof signal<SessionState>>;
  const authenticated = (tenantId: string | null): SessionState => ({
    status: 'authenticated',
    user: {
      userId: 'user-1', email: 'person@example.com', displayName: 'Example Person',
      emailVerified: true, platformRoles: [], memberships: tenantId
        ? [{ membershipId: `membership-${tenantId}`, tenantId, status: 'ACTIVE', roles: ['ANALYST'] }]
        : [],
      activeTenantId: tenantId, activeTenantRoles: tenantId ? ['ANALYST'] : [],
    },
  });

  beforeEach(async () => {
    sessionState = signal<SessionState>(authenticated('tenant-1'));
    await TestBed.configureTestingModule({
      imports: [Chat],
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        { provide: AuthSession, useValue: { state: sessionState, restore: vi.fn() } },
      ],
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function setup(): {
    fixture: ReturnType<typeof TestBed.createComponent<Chat>>;
    component: {
      draft: { set(value: string): void };
      messages: () => { kind: string; text: string; sources: unknown[] }[];
      error: () => string;
      sendMessage(): Promise<void>;
    };
  } {
    const fixture = TestBed.createComponent(Chat);
    fixture.detectChanges();
    return {
      fixture,
      component: fixture.componentInstance as unknown as {
        draft: { set(value: string): void };
        messages: () => { kind: string; text: string; sources: unknown[] }[];
        error: () => string;
        sendMessage(): Promise<void>;
      },
    };
  }

  it('sends a question and renders its answer with numbered source excerpts', async () => {
    const { fixture, component } = setup();
    component.draft.set('What is the leave policy?');
    const pending = component.sendMessage();
    const request = http.expectOne('/api/v1/rag/chat');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ message: 'What is the leave policy?' });
    request.flush({
      answer: 'Employees receive annual leave [1].',
      sources: [{
        documentId: 'doc-1', filename: 'People policy.pdf', chunkIndex: 2,
        excerpt: 'Employees receive 20 days of annual leave.', relevance: 0.82,
      }],
    });
    await pending;
    fixture.detectChanges();

    expect(component.messages().map((message) => message.kind)).toEqual(['user', 'assistant']);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('[1] People policy.pdf');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Employees receive 20 days');
    fixture.destroy();
  });

  it('explains when an answer has no document sources', async () => {
    const { fixture, component } = setup();
    component.draft.set('Hello');
    const pending = component.sendMessage();
    http.expectOne('/api/v1/rag/chat').flush({ answer: 'Hello! How can I help?', sources: [] });
    await pending;
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('No document sources were returned');
    fixture.destroy();
  });

  it('shows a recoverable error when chat is unavailable', async () => {
    const { fixture, component } = setup();
    component.draft.set('Question');
    const pending = component.sendMessage();
    http.expectOne('/api/v1/rag/chat').flush({}, { status: 503, statusText: 'Service Unavailable' });
    await pending;
    fixture.detectChanges();
    expect(component.error()).toContain('temporarily unavailable');
    fixture.destroy();
  });

  it('clears the local conversation when the active tenant changes and ignores the old reply', async () => {
    const { fixture, component } = setup();
    component.draft.set('Question for tenant one');
    const pending = component.sendMessage();
    const request = http.expectOne('/api/v1/rag/chat');
    sessionState.set(authenticated('tenant-2'));
    fixture.detectChanges();
    request.flush({ answer: 'Old tenant answer', sources: [] });
    await pending;
    fixture.detectChanges();

    expect(component.messages()).toEqual([]);
    expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('Old tenant answer');
    fixture.destroy();
  });

  it('asks the user to select an organization before sending', async () => {
    sessionState.set(authenticated(null));
    const { fixture, component } = setup();
    component.draft.set('Question');
    await component.sendMessage();
    expect(component.error()).toContain('Choose an organization');
    http.expectNone('/api/v1/rag/chat');
    fixture.destroy();
  });
});
