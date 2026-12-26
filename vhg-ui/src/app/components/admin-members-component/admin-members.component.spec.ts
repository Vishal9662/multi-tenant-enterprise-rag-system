import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AdminMembers } from './admin-members.component';
import { AuthSession, SessionState } from '../../auth-session';

interface RoleResponse {
  id: string;
  name: string;
  description: string | null;
  createdAt: string;
}

interface MembershipResponse {
  membershipId: string;
  tenantId: string;
  userId: string;
  email: string;
  displayName: string;
  status: string;
  roles: string[];
}

describe('AdminMembers', () => {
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
      activeTenantId: null,
      activeTenantRoles: [],
    },
  };

  const roles: RoleResponse[] = [
    { id: 'role-admin', name: 'TENANT_ADMIN', description: 'Administrator', createdAt: '2026-01-01T00:00:00Z' },
    { id: 'role-user', name: 'TENANT_USER', description: 'Member', createdAt: '2026-01-01T00:00:00Z' },
  ];

  const members: MembershipResponse[] = [
    {
      membershipId: 'membership-1', tenantId: 'tenant-1', userId: 'user-1',
      email: 'member@example.com', displayName: 'Member One', status: 'ACTIVE', roles: ['TENANT_USER'],
    },
    {
      membershipId: 'membership-2', tenantId: 'tenant-1', userId: 'user-2',
      email: 'invited@example.com', displayName: 'Invited Two', status: 'INVITED', roles: ['TENANT_USER'],
    },
  ];

  beforeEach(async () => {
    sessionState = signal<SessionState>(adminState);
    await TestBed.configureTestingModule({
      imports: [AdminMembers],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthSession, useValue: { state: sessionState } },
      ],
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  async function settle(): Promise<void> {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  }

  async function bootPlatformAdmin(
    tenants = [
      { id: 'tenant-1', slug: 'acme', name: 'Acme', status: 'ACTIVE' },
      { id: 'tenant-2', slug: 'closed', name: 'Closed', status: 'SUSPENDED' },
    ],
    tenantRoles: RoleResponse[] = roles,
    tenantMembers: MembershipResponse[] = members,
  ): Promise<ReturnType<typeof TestBed.createComponent<AdminMembers>>> {
    const fixture = TestBed.createComponent(AdminMembers);
    fixture.detectChanges();
    http.expectOne('/api/v1/admin/tenants?limit=100').flush(tenants);
    await settle();
    flushTenantData(tenantRoles, tenantMembers);
    await settle();
    fixture.detectChanges();
    return fixture;
  }

  function flushTenantData(
    tenantRoles: RoleResponse[] = roles,
    tenantMembers: MembershipResponse[] = members,
    tenantId = 'tenant-1',
  ): void {
    http.expectOne(`/api/v1/auth/admin/tenants/${tenantId}/roles`).flush(tenantRoles);
    http.expectOne(`/api/v1/auth/admin/tenants/${tenantId}/members`).flush(tenantMembers);
  }

  it('loads active organizations and their role catalog and members for platform admins', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      tenantId: () => string;
      tenants: () => { id: string }[];
      roles: () => RoleResponse[];
      members: () => MembershipResponse[];
    };

    expect(component.tenantId()).toBe('tenant-1');
    expect(component.tenants().map((tenant) => tenant.id)).toEqual(['tenant-1']);
    expect(component.roles().length).toBe(2);
    expect(component.members().length).toBe(2);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Members & roles');
  });

  it('creates a role after establishing the CSRF cookie and refreshes the catalog', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      newRoleName: { set(value: string): void };
      newRoleDescription: { set(value: string): void };
      createRole(): Promise<void>;
      roles: () => RoleResponse[];
      confirmation: () => string;
      actionError: () => string;
    };
    component.newRoleName.set('analyst');
    component.newRoleDescription.set('Reads documents');

    const pending = component.createRole();
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    const create = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/roles');
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual({ name: 'analyst', description: 'Reads documents' });
    create.flush({
      id: 'role-analyst', name: 'ANALYST', description: 'Reads documents', createdAt: '2026-01-01T00:00:00Z',
    });
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/roles').flush([
      ...roles,
      { id: 'role-analyst', name: 'ANALYST', description: 'Reads documents', createdAt: '2026-01-01T00:00:00Z' },
    ]);
    await pending;

    expect(component.roles().map((role) => role.name)).toContain('ANALYST');
    expect(component.confirmation()).toContain('ANALYST');
    expect(component.actionError()).toBe('');
  });

  it('invites a member with catalog roles and never renders or sends a link', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      inviteEmail: { set(value: string): void };
      toggleInviteRole(role: string, checked: boolean): void;
      invite(): Promise<void>;
      confirmation: () => string;
    };
    component.inviteEmail.set('new@example.com');
    component.toggleInviteRole('TENANT_ADMIN', true);

    const pending = component.invite();
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    const invite = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/invite');
    expect(invite.request.method).toBe('POST');
    expect(invite.request.body).toEqual({ email: 'new@example.com', roleNames: ['TENANT_ADMIN'] });
    invite.flush({
      invitationId: 'invitation-1',
      tenantId: 'tenant-1',
      userId: null,
      email: 'new@example.com',
      status: 'INVITED',
      roles: ['TENANT_ADMIN'],
      expiresAt: new Date().toISOString(),
    });
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members').flush(members);
    await pending;
    fixture.detectChanges();

    expect(component.confirmation()).toContain('emailed');
    expect(JSON.stringify(invite.request.body)).not.toContain('invitationUrl');
    expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('token=');
  });

  it('reports a failed delivery without claiming an invitation was sent', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      inviteEmail: { set(value: string): void };
      toggleInviteRole(role: string, checked: boolean): void;
      invite(): Promise<void>;
      actionError: () => string;
      confirmation: () => string;
    };
    component.inviteEmail.set('failed@example.com');
    component.toggleInviteRole('TENANT_USER', true);

    const pending = component.invite();
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/invite')
      .flush({}, { status: 503, statusText: 'Service Unavailable' });
    await pending;

    expect(component.actionError()).toContain('No invitation was created');
    expect(component.confirmation()).toBe('');
  });

  it('assigns member roles with PUT after CSRF and reloads members', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      startEditRoles(member: MembershipResponse): void;
      toggleEditingRole(role: string, checked: boolean): void;
      saveRoles(member: MembershipResponse): Promise<void>;
      confirmation: () => string;
      editingUserId: () => string;
    };
    component.startEditRoles(members[0]);
    component.toggleEditingRole('TENANT_ADMIN', true);
    component.toggleEditingRole('TENANT_USER', false);

    const pending = component.saveRoles(members[0]);
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    const update = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/user-1/roles');
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ roleNames: ['TENANT_ADMIN'] });
    update.flush({ ...members[0], roles: ['TENANT_ADMIN'] });
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members').flush([
      { ...members[0], roles: ['TENANT_ADMIN'] },
      members[1],
    ]);
    await pending;

    expect(component.confirmation()).toContain('member@example.com');
    expect(component.editingUserId()).toBe('');
  });

  it('activates, disables, and removes memberships', async () => {
    const fixture = await bootPlatformAdmin();
    const component = fixture.componentInstance as unknown as {
      activate(member: MembershipResponse): Promise<void>;
      disable(member: MembershipResponse): Promise<void>;
      requestRemove(member: MembershipResponse): void;
      cancelRemove(): void;
      remove(member: MembershipResponse): Promise<void>;
      confirmRemoveUserId: () => string;
      confirmation: () => string;
    };

    let pending = component.activate(members[1]);
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    let action = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/activate');
    expect(action.request.method).toBe('POST');
    expect(action.request.body).toEqual({ email: 'invited@example.com' });
    action.flush({ ...members[1], status: 'ACTIVE' });
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members').flush(members);
    await pending;
    expect(component.confirmation()).toContain('invited@example.com was activated');

    pending = component.disable(members[0]);
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    action = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/user-1/disable');
    expect(action.request.method).toBe('POST');
    action.flush({ ...members[0], status: 'DISABLED' });
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members').flush(members);
    await pending;
    expect(component.confirmation()).toContain('member@example.com was disabled');

    component.requestRemove(members[0]);
    expect(component.confirmRemoveUserId()).toBe('user-1');
    component.cancelRemove();
    expect(component.confirmRemoveUserId()).toBe('');
    component.requestRemove(members[0]);

    pending = component.remove(members[0]);
    http.expectOne('/bff/csrf').flush(null);
    await settle();
    action = http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members/user-1');
    expect(action.request.method).toBe('DELETE');
    action.flush(null);
    await settle();
    http.expectOne('/api/v1/auth/admin/tenants/tenant-1/members').flush([members[1]]);
    await pending;
    expect(component.confirmation()).toContain('member@example.com was removed');
    expect(component.confirmRemoveUserId()).toBe('');
  });

  it('uses tenant-admin endpoints for a non-platform TENANT_ADMIN', async () => {
    sessionState.set({
      status: 'authenticated',
      user: {
        ...adminState.user,
        platformRoles: [],
        memberships: [
          { membershipId: 'm1', tenantId: 'tenant-9', status: 'ACTIVE', roles: ['TENANT_ADMIN'] },
        ],
        activeTenantId: 'tenant-9',
        activeTenantRoles: ['TENANT_ADMIN'],
      },
    });
    const fixture = TestBed.createComponent(AdminMembers);
    fixture.detectChanges();
    await settle();
    http.expectOne('/api/v1/auth/tenants/tenant-9/roles').flush(roles);
    http.expectOne('/api/v1/auth/tenants/tenant-9/members').flush(members);
    await settle();
    fixture.detectChanges();

    const component = fixture.componentInstance as unknown as {
      mode: () => string;
      tenantId: () => string;
      tenants: () => { id: string }[];
    };
    expect(component.mode()).toBe('tenant');
    expect(component.tenantId()).toBe('tenant-9');
    expect(component.tenants().map((tenant) => tenant.id)).toEqual(['tenant-9']);
    http.expectNone('/api/v1/admin/tenants?limit=100');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Tenant roles');
  });

  it('does not expose the screen to users without an identity-admin role', () => {
    sessionState.set({
      status: 'authenticated',
      user: { ...adminState.user, platformRoles: [], memberships: [] },
    });
    const fixture = TestBed.createComponent(AdminMembers);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(host.textContent).toContain('platform administrators and organization administrators only');
    expect(host.querySelector('form')).toBeNull();
    http.expectNone('/api/v1/admin/tenants?limit=100');
  });
});
