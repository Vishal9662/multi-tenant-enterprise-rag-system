import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AuthSession, AuthenticatedUser } from './auth-session';

describe('AuthSession', () => {
  let session: AuthSession;
  let http: HttpTestingController;

  const basicUser: AuthenticatedUser = {
    userId: 'user-1',
    email: 'person@example.com',
    displayName: 'Example Person',
    emailVerified: true,
    platformRoles: [],
    memberships: [],
    activeTenantId: null,
    activeTenantRoles: [],
  };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    session = TestBed.inject(AuthSession);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('restores the signed-in user from the same-origin session endpoint', async () => {
    const restore = session.restore();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    http.expectOne('/api/v1/auth/me').flush(basicUser);

    await restore;
    expect(session.state()).toEqual({
      status: 'authenticated',
      user: basicUser,
    });
  });

  it('treats an expired session as anonymous', async () => {
    const restore = session.restore();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    http.expectOne('/api/v1/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' });

    await restore;
    expect(session.state()).toEqual({ status: 'anonymous' });
  });

  it('shows an unavailable state for other session lookup failures', async () => {
    const restore = session.restore();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    http.expectOne('/api/v1/auth/me').flush({}, { status: 503, statusText: 'Unavailable' });

    await restore;
    expect(session.state()).toEqual({ status: 'unavailable' });
  });

  it('persists the selected tenant server-side and refreshes the BFF token', async () => {
    const multiUser: AuthenticatedUser = {
      ...basicUser,
      memberships: [
        { membershipId: 'm1', tenantId: 'tenant-a', status: 'ACTIVE', roles: ['TENANT_USER'] },
        { membershipId: 'm2', tenantId: 'tenant-b', status: 'ACTIVE', roles: ['TENANT_ADMIN'] },
      ],
    };
    session.state.set({ status: 'authenticated', user: multiUser });

    const selection = session.selectTenant('tenant-b');
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    await Promise.resolve();
    const put = http.expectOne('/api/v1/auth/me/tenant');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ tenantId: 'tenant-b' });
    put.flush({
      ...multiUser,
      activeTenantId: 'tenant-b',
      activeTenantRoles: ['TENANT_ADMIN'],
    });
    await Promise.resolve();
    await Promise.resolve();
    const refresh = http.expectOne('/bff/refresh');
    expect(refresh.request.method).toBe('POST');
    refresh.flush(null);
    await selection;

    const state = session.state();
    expect(state.status).toBe('authenticated');
    if (state.status === 'authenticated') {
      expect(state.user.activeTenantId).toBe('tenant-b');
      expect(state.user.activeTenantRoles).toEqual(['TENANT_ADMIN']);
    }
  });

  it('keeps the previous state when tenant selection is rejected', async () => {
    const multiUser: AuthenticatedUser = {
      ...basicUser,
      memberships: [
        { membershipId: 'm1', tenantId: 'tenant-a', status: 'ACTIVE', roles: ['TENANT_USER'] },
        { membershipId: 'm2', tenantId: 'tenant-b', status: 'DISABLED', roles: ['TENANT_USER'] },
      ],
    };
    session.state.set({ status: 'authenticated', user: multiUser });

    const selection = session.selectTenant('tenant-b');
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    await Promise.resolve();
    http.expectOne('/api/v1/auth/me/tenant')
      .flush({ detail: 'No active membership for tenant' }, { status: 403, statusText: 'Forbidden' });
    await expect(selection).rejects.toBeTruthy();

    expect(session.state()).toEqual({ status: 'authenticated', user: multiUser });
    http.expectNone('/bff/refresh');
  });
});
