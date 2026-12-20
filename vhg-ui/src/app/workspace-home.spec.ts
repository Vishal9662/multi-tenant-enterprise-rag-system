import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthSession } from './auth-session';
import { WorkspaceHome } from './workspace-home';

describe('WorkspaceHome sign out', () => {
  let http: HttpTestingController;
  let session: AuthSession;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [WorkspaceHome],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(AuthSession);
    session.state.set({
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
});
