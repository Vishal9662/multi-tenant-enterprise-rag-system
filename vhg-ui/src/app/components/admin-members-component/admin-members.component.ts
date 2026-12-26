import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { AuthSession } from '../../auth-session';

interface TenantOption {
  id: string;
  label: string;
  status: string;
}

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

interface InvitationResponse {
  invitationId: string;
  tenantId: string;
  email: string;
  status: string;
  expiresAt: string;
}

type AdminMode = 'platform' | 'tenant' | 'none';

/**
 * Identity administration screen backed exclusively by auth-service tenant-management APIs.
 * Platform admins use /api/v1/auth/admin/tenants/{tenantId}/..., tenant admins use
 * /api/v1/auth/tenants/{tenantId}/...; authorization is always enforced by auth-service.
 */
@Component({
  selector: 'app-admin-members',
  imports: [FormsModule],
  templateUrl: './admin-members.component.html',
  styleUrl: './admin-members.component.scss',
})
export class AdminMembers {
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);

  protected readonly mode = computed<AdminMode>(() => {
    const state = this.session.state();
    if (state.status !== 'authenticated') return 'none';
    if (state.user.platformRoles.includes('vhg-platform-admin')) return 'platform';
    const isTenantAdmin = state.user.memberships.some(
      (membership) => membership.status === 'ACTIVE' && membership.roles.includes('TENANT_ADMIN'),
    );
    return isTenantAdmin ? 'tenant' : 'none';
  });

  protected readonly tenants = signal<TenantOption[]>([]);
  protected readonly tenantId = signal('');
  protected readonly roles = signal<RoleResponse[]>([]);
  protected readonly members = signal<MembershipResponse[]>([]);
  protected readonly loadingTenants = signal(true);
  protected readonly loadingTenantData = signal(false);
  protected readonly loadError = signal('');
  protected readonly tenantDataError = signal('');
  protected readonly actionError = signal('');
  protected readonly confirmation = signal('');

  protected readonly newRoleName = signal('');
  protected readonly newRoleDescription = signal('');
  protected readonly creatingRole = signal(false);

  protected readonly inviteEmail = signal('');
  protected readonly inviteRoles = signal<Set<string>>(new Set());
  protected readonly inviting = signal(false);

  protected readonly editingUserId = signal('');
  protected readonly editingRoles = signal<Set<string>>(new Set());
  protected readonly busyKey = signal('');
  protected readonly confirmRemoveUserId = signal('');

  ngOnInit(): void {
    if (this.mode() === 'none') {
      this.loadingTenants.set(false);
      return;
    }
    void this.loadTenants();
  }

  protected async loadTenants(): Promise<void> {
    this.loadingTenants.set(true);
    this.loadError.set('');
    if (this.mode() === 'platform') {
      console.info('Admin tenant list request started');
      try {
        const tenants = await firstValueFrom(
          this.http.get<TenantOption[]>('/api/v1/admin/tenants?limit=100'),
        );
        const active = tenants
          .filter((tenant) => tenant.status === 'ACTIVE')
          .map((tenant) => ({
            id: tenant.id,
            label: this.formatTenant(tenant as unknown as { id: string; name?: string; slug?: string }),
            status: tenant.status,
          }));
        this.tenants.set(active);
        console.info('Admin tenant list request completed', { count: active.length });
      } catch (error) {
        console.warn('Admin tenant list request failed', { status: this.httpStatus(error) });
        this.loadError.set(this.errorMessage(error, 'We could not load the organizations.'));
        this.loadingTenants.set(false);
        return;
      }
    } else {
      const state = this.session.state();
      const memberships = state.status === 'authenticated' ? state.user.memberships : [];
      const managed = new Map<string, TenantOption>();
      for (const membership of memberships) {
        if (membership.status === 'ACTIVE' && membership.roles.includes('TENANT_ADMIN')) {
          managed.set(membership.tenantId, {
            id: membership.tenantId,
            label: `Organization ${this.shortTenant(membership.tenantId)}`,
            status: membership.status,
          });
        }
      }
      this.tenants.set([...managed.values()]);
      console.info('Tenant admin organizations resolved from memberships', { count: managed.size });
    }
    if (!this.tenantId() && this.tenants().length > 0) {
      this.tenantId.set(this.tenants()[0].id);
    }
    this.loadingTenants.set(false);
    if (this.tenantId()) {
      await this.loadTenantData();
    }
  }

  protected async selectTenant(tenantId: string): Promise<void> {
    if (tenantId === this.tenantId()) return;
    this.tenantId.set(tenantId);
    this.actionError.set('');
    this.confirmation.set('');
    this.editingUserId.set('');
    this.confirmRemoveUserId.set('');
    this.inviteRoles.set(new Set());
    this.roles.set([]);
    this.members.set([]);
    await this.loadTenantData();
  }

  protected async loadTenantData(): Promise<void> {
    const tenantId = this.tenantId();
    if (!tenantId) return;
    this.loadingTenantData.set(true);
    this.tenantDataError.set('');
    console.info('Tenant identity data request started', { tenantId, mode: this.mode() });
    try {
      const [roles, members] = await Promise.all([
        firstValueFrom(this.http.get<RoleResponse[]>(`${this.baseUrl()}/roles`)),
        firstValueFrom(this.http.get<MembershipResponse[]>(`${this.baseUrl()}/members`)),
      ]);
      if (tenantId !== this.tenantId()) return;
      this.roles.set(roles);
      this.members.set(members);
      console.info('Tenant identity data request completed', {
        tenantId, roleCount: roles.length, memberCount: members.length,
      });
    } catch (error) {
      if (tenantId !== this.tenantId()) return;
      console.warn('Tenant identity data request failed', { tenantId, status: this.httpStatus(error) });
      this.tenantDataError.set(this.errorMessage(error, 'We could not load roles and members.'));
    } finally {
      this.loadingTenantData.set(false);
    }
  }

  protected async createRole(): Promise<void> {
    this.actionError.set('');
    this.confirmation.set('');
    const tenantId = this.tenantId();
    const name = this.newRoleName().trim();
    const description = this.newRoleDescription().trim();
    if (!tenantId || !name) {
      this.actionError.set('Enter a role name.');
      return;
    }
    this.creatingRole.set(true);
    console.info('Tenant role create request started', { tenantId });
    try {
      await this.csrf();
      const role = await firstValueFrom(this.http.post<RoleResponse>(`${this.baseUrl()}/roles`, {
        name,
        description: description || null,
      }));
      this.newRoleName.set('');
      this.newRoleDescription.set('');
      this.confirmation.set(`Role ${role.name} was created.`);
      console.info('Tenant role create request completed', { tenantId, roleId: role.id });
      await this.loadRoles();
    } catch (error) {
      console.warn('Tenant role create request failed', { tenantId, status: this.httpStatus(error) });
      this.actionError.set(this.errorMessage(error, 'We could not create the role.'));
    } finally {
      this.creatingRole.set(false);
    }
  }

  protected toggleInviteRole(role: string, checked: boolean): void {
    this.inviteRoles.update((current) => {
      const next = new Set(current);
      checked ? next.add(role) : next.delete(role);
      return next;
    });
  }

  protected async invite(): Promise<void> {
    this.actionError.set('');
    this.confirmation.set('');
    const tenantId = this.tenantId();
    const email = this.inviteEmail().trim();
    const roleNames = [...this.inviteRoles()].sort();
    if (!tenantId) {
      this.actionError.set('Choose an organization.');
      return;
    }
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/.test(email)) {
      this.actionError.set('Enter a valid email address.');
      return;
    }
    if (roleNames.length === 0) {
      this.actionError.set('Choose at least one role.');
      return;
    }
    this.inviting.set(true);
    console.info('Tenant invitation request started', { tenantId, roleCount: roleNames.length });
    try {
      await this.csrf();
      const response = await firstValueFrom(
        this.http.post<InvitationResponse>(`${this.baseUrl()}/members/invite`, { email, roleNames }),
      );
      this.inviteEmail.set('');
      this.inviteRoles.set(new Set());
      this.confirmation.set(`Invitation sent to ${email}. The one-time link was emailed and is not shown here.`);
      console.info('Tenant invitation request completed', {
        tenantId: response.tenantId,
        invitationId: response.invitationId,
        status: response.status,
      });
      await this.loadMembers();
    } catch (error) {
      console.warn('Tenant invitation request failed', { tenantId, status: this.httpStatus(error) });
      this.actionError.set(this.errorMessage(
        error,
        'We could not send the invitation. Please try again.',
        'The invitation email could not be delivered. No invitation was created.',
      ));
    } finally {
      this.inviting.set(false);
    }
  }

  protected startEditRoles(member: MembershipResponse): void {
    this.actionError.set('');
    this.confirmation.set('');
    this.confirmRemoveUserId.set('');
    this.editingUserId.set(member.userId);
    this.editingRoles.set(new Set(member.roles));
  }

  protected cancelEditRoles(): void {
    this.editingUserId.set('');
    this.editingRoles.set(new Set());
  }

  protected toggleEditingRole(role: string, checked: boolean): void {
    this.editingRoles.update((current) => {
      const next = new Set(current);
      checked ? next.add(role) : next.delete(role);
      return next;
    });
  }

  protected async saveRoles(member: MembershipResponse): Promise<void> {
    this.actionError.set('');
    this.confirmation.set('');
    const tenantId = this.tenantId();
    const roleNames = [...this.editingRoles()].sort();
    const key = `roles:${member.userId}`;
    this.busyKey.set(key);
    console.info('Tenant member roles update started', { tenantId, userId: member.userId, roleCount: roleNames.length });
    try {
      await this.csrf();
      await firstValueFrom(
        this.http.put<MembershipResponse>(`${this.baseUrl()}/members/${member.userId}/roles`, { roleNames }),
      );
      this.cancelEditRoles();
      this.confirmation.set(`Roles updated for ${member.email}.`);
      console.info('Tenant member roles update completed', { tenantId, userId: member.userId, roleCount: roleNames.length });
      await this.loadMembers();
    } catch (error) {
      console.warn('Tenant member roles update failed', {
        tenantId, userId: member.userId, status: this.httpStatus(error),
      });
      this.actionError.set(this.errorMessage(error, 'We could not update the member roles.'));
    } finally {
      this.busyKey.set('');
    }
  }

  protected async activate(member: MembershipResponse): Promise<void> {
    await this.memberAction(member, 'activate', 'Tenant member activation', async (tenantId) => {
      await this.csrf();
      await firstValueFrom(
        this.http.post<MembershipResponse>(`${this.baseUrl()}/members/activate`, { email: member.email }),
      );
      this.confirmation.set(`${member.email} was activated.`);
      console.info('Tenant member activation completed', { tenantId, userId: member.userId });
    });
  }

  protected async disable(member: MembershipResponse): Promise<void> {
    await this.memberAction(member, 'disable', 'Tenant member disable', async (tenantId) => {
      await this.csrf();
      await firstValueFrom(
        this.http.post<MembershipResponse>(`${this.baseUrl()}/members/${member.userId}/disable`, {}),
      );
      this.confirmation.set(`${member.email} was disabled.`);
      console.info('Tenant member disable completed', { tenantId, userId: member.userId });
    });
  }

  protected requestRemove(member: MembershipResponse): void {
    this.actionError.set('');
    this.confirmation.set('');
    this.editingUserId.set('');
    this.confirmRemoveUserId.set(member.userId);
  }

  protected cancelRemove(): void {
    this.confirmRemoveUserId.set('');
  }

  protected async remove(member: MembershipResponse): Promise<void> {
    await this.memberAction(member, 'remove', 'Tenant member removal', async (tenantId) => {
      await this.csrf();
      await firstValueFrom(this.http.delete<void>(`${this.baseUrl()}/members/${member.userId}`));
      this.confirmRemoveUserId.set('');
      this.confirmation.set(`${member.email} was removed from this organization.`);
      console.info('Tenant member removal completed', { tenantId, userId: member.userId });
    });
  }

  protected tenantLabel(tenantId: string | null): string {
    return this.tenants().find((tenant) => tenant.id === tenantId)?.label ?? this.shortTenant(tenantId ?? '');
  }

  protected shortTenant(tenantId: string): string {
    return tenantId.length > 8 ? `${tenantId.slice(0, 8)}…` : tenantId;
  }

  protected roleListText(roles: string[]): string {
    return roles.length > 0 ? roles.join(', ') : 'No roles';
  }

  private async memberAction(
    member: MembershipResponse,
    action: string,
    logLabel: string,
    work: (tenantId: string) => Promise<void>,
  ): Promise<void> {
    this.actionError.set('');
    this.confirmation.set('');
    const tenantId = this.tenantId();
    if (!tenantId) return;
    const key = `${action}:${member.userId}`;
    this.busyKey.set(key);
    console.info(`${logLabel} started`, { tenantId, userId: member.userId });
    try {
      await work(tenantId);
      await this.loadMembers();
    } catch (error) {
      console.warn(`${logLabel} failed`, { tenantId, userId: member.userId, status: this.httpStatus(error) });
      this.actionError.set(this.errorMessage(error, 'We could not complete this action.'));
    } finally {
      this.busyKey.set('');
    }
  }

  private async loadRoles(): Promise<void> {
    const tenantId = this.tenantId();
    if (!tenantId) return;
    try {
      const roles = await firstValueFrom(this.http.get<RoleResponse[]>(`${this.baseUrl()}/roles`));
      if (tenantId !== this.tenantId()) return;
      this.roles.set(roles);
    } catch (error) {
      console.warn('Tenant role catalog refresh failed', { tenantId, status: this.httpStatus(error) });
      this.actionError.set('The role was changed, but the catalog could not be refreshed. Reload the page.');
    }
  }

  private async loadMembers(): Promise<void> {
    const tenantId = this.tenantId();
    if (!tenantId) return;
    try {
      const members = await firstValueFrom(this.http.get<MembershipResponse[]>(`${this.baseUrl()}/members`));
      if (tenantId !== this.tenantId()) return;
      this.members.set(members);
    } catch (error) {
      console.warn('Tenant member list refresh failed', { tenantId, status: this.httpStatus(error) });
      this.actionError.set('The action completed, but the member list could not be refreshed. Reload the page.');
    }
  }

  private baseUrl(): string {
    const tenantId = encodeURIComponent(this.tenantId());
    return this.mode() === 'platform'
      ? `/api/v1/auth/admin/tenants/${tenantId}`
      : `/api/v1/auth/tenants/${tenantId}`;
  }

  private async csrf(): Promise<void> {
    await firstValueFrom(this.http.get<void>('/bff/csrf'));
  }

  private formatTenant(tenant: { id: string; name?: string; slug?: string }): string {
    if (tenant.name && tenant.slug) return `${tenant.name} (${tenant.slug})`;
    return tenant.name ?? tenant.slug ?? `Organization ${this.shortTenant(tenant.id)}`;
  }

  private httpStatus(error: unknown): number | null {
    return error instanceof HttpErrorResponse ? error.status : null;
  }

  private errorMessage(error: unknown, fallback: string, serviceUnavailable = ''): string {
    if (!(error instanceof HttpErrorResponse)) return fallback;
    if (error.status === 503 && serviceUnavailable) return serviceUnavailable;
    if (error.status === 403) return 'Your account does not have permission to complete this action.';
    if (error.status === 404) return 'That record no longer exists. Refresh and try again.';
    if (error.status === 0 || error.status >= 500) return 'The service is temporarily unavailable. Please try again.';
    const detail = error.error?.detail;
    return typeof detail === 'string' && detail.trim() ? detail : fallback;
  }
}
