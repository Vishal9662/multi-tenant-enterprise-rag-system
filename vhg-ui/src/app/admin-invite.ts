import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { AuthSession } from './auth-session';

interface TenantOption {
  id: string;
  slug: string;
  name: string;
  status: string;
}

interface InvitationResponse {
  invitationId: string;
  tenantId: string;
  email: string;
  status: string;
  expiresAt: string;
}

/** Platform-admin invitation form. The one-time link is emailed; it is never rendered here. */
@Component({
  selector: 'app-admin-invite',
  imports: [FormsModule],
  templateUrl: './admin-invite.html',
  styleUrl: './admin-invite.scss',
})
export class AdminInvite {
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);

  protected readonly tenants = signal<TenantOption[]>([]);
  protected readonly tenantId = signal('');
  protected readonly email = signal('');
  protected readonly roleNames = signal('tenant-user');
  protected readonly loading = signal(true);
  protected readonly submitting = signal(false);
  protected readonly loadError = signal('');
  protected readonly formError = signal('');
  protected readonly confirmation = signal('');

  protected readonly isAdmin = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated'
      && state.user.platformRoles.includes('vhg-platform-admin');
  });

  ngOnInit(): void {
    if (!this.isAdmin()) {
      this.loading.set(false);
      return;
    }
    void this.loadTenants();
  }

  protected async loadTenants(): Promise<void> {
    this.loading.set(true);
    this.loadError.set('');
    console.info('Tenant list request started');
    try {
      const tenants = await firstValueFrom(
        this.http.get<TenantOption[]>('/api/v1/admin/tenants?limit=100'),
      );
      this.tenants.set(tenants.filter((tenant) => tenant.status === 'ACTIVE'));
      if (!this.tenantId() && this.tenants().length > 0) {
        this.tenantId.set(this.tenants()[0].id);
      }
      console.info('Tenant list request completed', { count: tenants.length });
    } catch (error) {
      console.warn('Tenant list request failed', { status: this.httpStatus(error) });
      this.loadError.set(this.errorMessage(error, 'We could not load the organizations.'));
    } finally {
      this.loading.set(false);
    }
  }

  protected async invite(): Promise<void> {
    this.formError.set('');
    this.confirmation.set('');
    const tenantId = this.tenantId();
    const email = this.email().trim();
    const roles = this.roleNames().split(',').map((role) => role.trim()).filter(Boolean);

    if (!tenantId) {
      this.formError.set('Choose an organization.');
      return;
    }
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/.test(email)) {
      this.formError.set('Enter a valid email address.');
      return;
    }
    if (roles.length === 0) {
      this.formError.set('Enter at least one role.');
      return;
    }

    this.submitting.set(true);
    console.info('Tenant invitation request started', { tenantId, roleCount: roles.length });
    try {
      await firstValueFrom(this.http.get<void>('/bff/csrf'));
      const response = await firstValueFrom(this.http.post<InvitationResponse>(
        `/api/v1/auth/admin/tenants/${encodeURIComponent(tenantId)}/members/invite`,
        { email, roleNames: roles },
      ));
      this.confirmation.set(`Invitation sent to ${email}. The one-time link was emailed and is not shown here.`);
      this.email.set('');
      console.info('Tenant invitation request completed', {
        tenantId: response.tenantId,
        invitationId: response.invitationId,
        status: response.status,
      });
    } catch (error) {
      console.warn('Tenant invitation request failed', { tenantId, status: this.httpStatus(error) });
      this.formError.set(this.errorMessage(error, 'We could not send the invitation. Please try again.'));
    } finally {
      this.submitting.set(false);
    }
  }

  private httpStatus(error: unknown): number | null {
    return error instanceof HttpErrorResponse ? error.status : null;
  }

  private errorMessage(error: unknown, fallback: string): string {
    if (!(error instanceof HttpErrorResponse)) return fallback;
    if (error.status === 503) return 'The invitation email could not be delivered. No invitation was created.';
    if (error.status === 403) return 'Your account does not have permission to complete this action.';
    if (error.status === 0 || error.status >= 500) return 'The service is temporarily unavailable. Please try again.';
    const detail = error.error?.detail;
    return typeof detail === 'string' && detail.trim() ? detail : fallback;
  }
}
