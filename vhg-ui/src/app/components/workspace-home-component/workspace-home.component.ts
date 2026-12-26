import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthSession, Membership } from '../../auth-session';

@Component({
  selector: 'app-workspace-home',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './workspace-home.component.html',
  styleUrl: './workspace-home.component.scss',
})
export class WorkspaceHome {
  protected readonly session = inject(AuthSession);
  protected readonly switchingTenant = signal(false);
  protected readonly tenantError = signal('');
  protected readonly user = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated' ? state.user : null;
  });
  protected readonly isPlatformAdmin = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated'
      && state.user.platformRoles.includes('vhg-platform-admin');
  });
  protected readonly isTenantAdmin = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated'
      && state.user.memberships.some(
        (membership) => membership.status === 'ACTIVE' && membership.roles.includes('TENANT_ADMIN'),
      );
  });
  protected readonly activeMemberships = computed<Membership[]>(() => {
    const currentUser = this.user();
    return currentUser
      ? currentUser.memberships.filter((membership) => membership.status === 'ACTIVE')
      : [];
  });
  protected readonly activeTenantId = computed(() => {
    const currentUser = this.user();
    if (!currentUser) return null;
    if (currentUser.activeTenantId) return currentUser.activeTenantId;
    const active = this.activeMemberships();
    return active.length === 1 ? active[0].tenantId : null;
  });

  protected async selectTenant(event: Event): Promise<void> {
    const tenantId = (event.target as HTMLSelectElement).value;
    if (!tenantId || tenantId === this.activeTenantId() || this.switchingTenant()) return;
    this.switchingTenant.set(true);
    this.tenantError.set('');
    try {
      await this.session.selectTenant(tenantId);
    } catch {
      this.tenantError.set('We could not switch organizations. Please try again.');
    } finally {
      this.switchingTenant.set(false);
    }
  }

  protected shortTenant(tenantId: string): string {
    return tenantId.length > 8 ? `${tenantId.slice(0, 8)}…` : tenantId;
  }
}
