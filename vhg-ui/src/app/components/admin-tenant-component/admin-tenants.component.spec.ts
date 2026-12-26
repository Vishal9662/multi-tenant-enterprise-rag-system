import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AdminTenants } from './admin-tenants.component';
import { AuthSession, SessionState } from '../../auth-session';

describe('AdminTenants', () => {
  let http: HttpTestingController;
  let state: ReturnType<typeof signal<SessionState>>;
  const platformAdmin: SessionState = {
    status: 'authenticated',
    user: {
      userId: 'platform-admin', email: 'operator@example.com', displayName: 'Operator',
      emailVerified: true, platformRoles: ['vhg-platform-admin'], memberships: [],
      activeTenantId: null, activeTenantRoles: [],
    },
  };

  beforeEach(async () => {
    state = signal(platformAdmin);
    await TestBed.configureTestingModule({
      imports: [AdminTenants],
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        { provide: AuthSession, useValue: { state } },
      ],
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('creates an organization with initial roles and requests an initial admin invitation', async () => {
    const fixture = TestBed.createComponent(AdminTenants);
    const component = fixture.componentInstance as unknown as {
      name: { set(value: string): void };
      slug: { set(value: string): void };
      adminEmail: { set(value: string): void };
      roleName: { set(value: string): void };
      roleDescription: { set(value: string): void };
      addRole(): void;
      toggleAdminRole(name: string, checked: boolean): void;
      createTenant(): Promise<void>;
      success: () => string;
    };
    component.name.set('Acme Corporation');
    component.slug.set('acme');
    component.adminEmail.set('admin@acme.example');
    component.roleName.set('analyst');
    component.roleDescription.set('Read approved material');
    component.addRole();
    component.toggleAdminRole('ANALYST', true);

    const pending = component.createTenant();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    const request = http.expectOne('/api/v1/admin/tenants');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      name: 'Acme Corporation', slug: 'acme', externalId: null,
      initialRoles: [{ name: 'ANALYST', description: 'Read approved material' }],
      initialAdmin: { email: 'admin@acme.example', roleNames: ['ANALYST'] },
    });
    request.flush({ id: 'tenant-1', name: 'Acme Corporation', slug: 'acme', status: 'ACTIVE' });
    await pending;

    expect(component.success()).toContain('invitation was sent');
    fixture.destroy();
  });

  it('does not submit for a non-platform administrator', async () => {
    state.set({
      status: 'authenticated',
      user: { ...platformAdmin.user, platformRoles: [] },
    });
    const fixture = TestBed.createComponent(AdminTenants);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('platform administrators only');
    expect(http.match(() => true)).toHaveLength(0);
    fixture.destroy();
  });

  it('shows a clear conflict error when the slug is already registered', async () => {
    const fixture = TestBed.createComponent(AdminTenants);
    const component = fixture.componentInstance as unknown as {
      name: { set(value: string): void };
      slug: { set(value: string): void };
      adminEmail: { set(value: string): void };
      createTenant(): Promise<void>;
      error: () => string;
    };
    component.name.set('Acme');
    component.slug.set('acme');
    component.adminEmail.set('admin@acme.example');
    const pending = component.createTenant();
    http.expectOne('/bff/csrf').flush(null);
    await Promise.resolve();
    http.expectOne('/api/v1/admin/tenants').flush({}, { status: 409, statusText: 'Conflict' });
    await pending;
    expect(component.error()).toContain('slug');
    fixture.destroy();
  });
});
