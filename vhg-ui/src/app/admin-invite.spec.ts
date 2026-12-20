import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AdminInvite } from './admin-invite';
import { AuthSession, SessionState } from './auth-session';

describe('AdminInvite', () => {
  let http: HttpTestingController;
  let sessionState: ReturnType<typeof signal<SessionState>>;

  const adminState: SessionState = {
    status: 'authenticated',
    user: {
      userId: 'admin-1',
      email: 'admin@example.com',
      displayName: 'Admin',
      emailVerified: true,
      platformRoles: ['vhg-platform-admin'],
      memberships: [],
    },
  };

  beforeEach(async () => {
    sessionState = signal<SessionState>(adminState);
    await TestBed.configureTestingModule({
      imports: [AdminInvite],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthSession, useValue: { state: sessionState } },
      ],
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function createFixture() {
    const fixture = TestBed.createComponent(AdminInvite);
    fixture.detectChanges();
    return fixture;
  }

  async function flushTenants(tenantId = 'tenant-1'): Promise<void> {
    http.expectOne('/api/v1/admin/tenants?limit=100').flush([
      { id: tenantId, slug: 'acme', name: 'Acme', status: 'ACTIVE' },
      { id: 'tenant-2', slug: 'closed', name: 'Closed', status: 'SUSPENDED' },
    ]);
    await Promise.resolve();
    await Promise.resolve();
  }

  it('loads only active organizations for platform admins', async () => {
    const fixture = createFixture();
    await flushTenants();

    const component = fixture.componentInstance as unknown as { tenantId: { (): string }; tenants: { (): { id: string }[] } };
    expect(component.tenantId()).toBe('tenant-1');
    expect(component.tenants().length).toBe(1);
  });

  it('posts the invitation after establishing the CSRF cookie and never shows a link', async () => {
    const fixture = createFixture();
    await flushTenants();
    const component = fixture.componentInstance as unknown as {
      email: { set(value: string): void };
      roleNames: { set(value: string): void };
      invite(): Promise<void>;
      confirmation(): string;
    };
    component.email.set('new@example.com');
    component.roleNames.set('tenant-user, tenant-admin');

    const pending = component.invite();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    const inviteRequest = http.expectOne(
      '/api/v1/auth/admin/tenants/tenant-1/members/invite',
    );
    expect(inviteRequest.request.method).toBe('POST');
    expect(inviteRequest.request.body).toEqual({
      email: 'new@example.com',
      roleNames: ['tenant-user', 'tenant-admin'],
    });
    inviteRequest.flush({
      invitationId: 'invitation-1',
      tenantId: 'tenant-1',
      email: 'new@example.com',
      status: 'INVITED',
      expiresAt: new Date().toISOString(),
    });
    await pending;
    fixture.detectChanges();

    expect(component.confirmation()).toContain('emailed');
    expect(JSON.stringify(inviteRequest.request.body)).not.toContain('invitationUrl');
    expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('token=');
  });

  it('reports a failed delivery without claiming an invitation was sent', async () => {
    const fixture = createFixture();
    await flushTenants();
    const component = fixture.componentInstance as unknown as {
      email: { set(value: string): void };
      invite(): Promise<void>;
      formError(): string;
      confirmation(): string;
    };
    component.email.set('failed@example.com');

    const pending = component.invite();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/invite')
      .flush({}, { status: 503, statusText: 'Service Unavailable' });
    await pending;

    expect(component.formError()).toContain('No invitation was created');
    expect(component.confirmation()).toBe('');
  });

  it('does not expose the form to non-admins', () => {
    sessionState.set({
      status: 'authenticated',
      user: { ...adminState.user, platformRoles: [] },
    });
    const fixture = createFixture();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain('platform administrators only');
    expect((fixture.nativeElement as HTMLElement).querySelector('form')).toBeNull();
    http.expectNone('/api/v1/admin/tenants?limit=100');
  });
});
