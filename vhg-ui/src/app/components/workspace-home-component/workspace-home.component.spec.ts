import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthSession, AuthenticatedUser } from '../../auth-session';
import { WorkspaceHome } from './workspace-home.component';

describe('WorkspaceHome', () => {
  let http: HttpTestingController;
  let session: AuthSession;

  const baseUser: AuthenticatedUser = {
    userId: 'user-1',
    email: 'person@example.com',
    displayName: 'Example Person',
    emailVerified: true,
    platformRoles: [],
    memberships: [],
    activeTenantId: null,
    activeTenantRoles: [],
  };

  const multiUser: AuthenticatedUser = {
    ...baseUser,
    memberships: [
      { membershipId: 'm1', tenantId: 'tenant-aaaaaaaa', status: 'ACTIVE', roles: ['TENANT_USER'] },
      { membershipId: 'm2', tenantId: 'tenant-bbbbbbbb', status: 'ACTIVE', roles: ['TENANT_ADMIN'] },
    ],
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [WorkspaceHome],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(AuthSession);
    session.state.set({
      status: 'authenticated',
      user: baseUser,
    });
  });

  afterEach(() => http.verify());

  it('shows a labelled sign-out control and revokes the session when clicked', async () => {
    const fixture = TestBed.createComponent(WorkspaceHome);
    fixture.detectChanges();

    const button = Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('button'),
    ).find((candidate) => candidate.getAttribute('aria-label') === 'Sign out');

    expect(button).toBeDefined();
    expect(button!.textContent).toContain('Sign out');

    button!.click();
    http.expectOne('/bff/logout').flush(null);
    await fixture.whenStable();

    expect(session.state().status).toBe('anonymous');
  });

  it('shows a tenant selector for multiple active memberships and refreshes after selection', async () => {
    session.state.set({ status: 'authenticated', user: multiUser });
    const fixture = TestBed.createComponent(WorkspaceHome);
    fixture.detectChanges();

    const select = (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLSelectElement>('select[aria-label="Active organization"]');
    expect(select).not.toBeNull();
    expect(select!.options.length).toBe(3);
    expect(select!.options[0].textContent).toContain('Choose an organization');

    select!.value = 'tenant-bbbbbbbb';
    select!.dispatchEvent(new Event('change'));
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    await Promise.resolve();
    const put = http.expectOne('/api/v1/auth/me/tenant');
    expect(put.request.body).toEqual({ tenantId: 'tenant-bbbbbbbb' });
    put.flush({
      ...multiUser,
      activeTenantId: 'tenant-bbbbbbbb',
      activeTenantRoles: ['TENANT_ADMIN'],
    });
    await Promise.resolve();
    await Promise.resolve();
    http.expectOne('/bff/refresh').flush(null);
    await fixture.whenStable();
    fixture.detectChanges();

    const updated = session.state();
    expect(updated.status).toBe('authenticated');
    if (updated.status === 'authenticated') {
      expect(updated.user.activeTenantId).toBe('tenant-bbbbbbbb');
    }
    expect(select!.value).toBe('tenant-bbbbbbbb');
  });

  it('shows the active organization without a selector for a single active membership', () => {
    session.state.set({
      status: 'authenticated',
      user: {
        ...baseUser,
        memberships: [
          { membershipId: 'm1', tenantId: 'tenant-aaaaaaaa', status: 'ACTIVE', roles: ['TENANT_USER'] },
        ],
        activeTenantId: 'tenant-aaaaaaaa',
        activeTenantRoles: ['TENANT_USER'],
      },
    });
    const fixture = TestBed.createComponent(WorkspaceHome);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('select[aria-label="Active organization"]')).toBeNull();
    expect(host.querySelector('.tenant-single')?.textContent).toContain('tenant-a');
  });

  it('reports a failed tenant switch', async () => {
    session.state.set({ status: 'authenticated', user: multiUser });
    const fixture = TestBed.createComponent(WorkspaceHome);
    fixture.detectChanges();

    const select = (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLSelectElement>('select[aria-label="Active organization"]')!;
    select.value = 'tenant-bbbbbbbb';
    select.dispatchEvent(new Event('change'));
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    await Promise.resolve();
    const put = http.expectOne('/api/v1/auth/me/tenant');
    put.flush({
      ...multiUser,
      activeTenantId: 'tenant-bbbbbbbb',
      activeTenantRoles: ['TENANT_ADMIN'],
    });
    await Promise.resolve();
    await Promise.resolve();
    http.expectOne('/bff/refresh').flush({}, { status: 503, statusText: 'Unavailable' });
    await fixture.whenStable();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain('could not switch organizations');
  });
});
