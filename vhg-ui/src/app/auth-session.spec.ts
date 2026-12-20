import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AuthSession } from './auth-session';

describe('AuthSession', () => {
  let session: AuthSession;
  let http: HttpTestingController;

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
    http.expectOne('/api/v1/auth/me').flush({
      userId: 'user-1',
      email: 'person@example.com',
      displayName: 'Example Person',
      emailVerified: true,
      platformRoles: [],
      memberships: [],
    });

    await restore;
    expect(session.state()).toEqual({
      status: 'authenticated',
      user: {
        userId: 'user-1',
        email: 'person@example.com',
        displayName: 'Example Person',
        emailVerified: true,
        platformRoles: [],
        memberships: [],
      },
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
});
