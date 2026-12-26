import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { AuthSession } from '../../auth-session';

interface InitialRole {
  name: string;
  description: string;
}

interface TenantCreated {
  id: string;
  name: string;
  slug: string;
  status: string;
}

@Component({
  selector: 'app-admin-tenants',
  imports: [FormsModule],
  templateUrl: './admin-tenants.component.html',
  styleUrl: './admin-tenants.component.scss',
})
export class AdminTenants {
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);

  protected readonly isPlatformAdmin = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated'
      && state.user.platformRoles.includes('vhg-platform-admin');
  });
  protected readonly name = signal('');
  protected readonly slug = signal('');
  protected readonly externalId = signal('');
  protected readonly adminEmail = signal('');
  protected readonly roles = signal<InitialRole[]>([]);
  protected readonly extraAdminRoles = signal<Set<string>>(new Set());
  protected readonly roleName = signal('');
  protected readonly roleDescription = signal('');
  protected readonly submitting = signal(false);
  protected readonly error = signal('');
  protected readonly success = signal('');

  protected addRole(): void {
    const name = this.roleName().trim().toUpperCase();
    if (!name || this.roles().length >= 50 || this.roles().some((role) => role.name === name)) return;
    this.roles.update((roles) => [...roles, { name, description: this.roleDescription().trim() }]);
    this.extraAdminRoles.update((selected) => new Set(selected));
    this.roleName.set('');
    this.roleDescription.set('');
  }

  protected removeRole(name: string): void {
    this.roles.update((roles) => roles.filter((role) => role.name !== name));
    this.extraAdminRoles.update((selected) => {
      const next = new Set(selected);
      next.delete(name);
      return next;
    });
  }

  protected toggleAdminRole(name: string, checked: boolean): void {
    this.extraAdminRoles.update((selected) => {
      const next = new Set(selected);
      checked ? next.add(name) : next.delete(name);
      return next;
    });
  }

  protected async createTenant(): Promise<void> {
    if (!this.isPlatformAdmin() || this.submitting()) return;
    const name = this.name().trim();
    const slug = this.slug().trim().toLowerCase();
    const email = this.adminEmail().trim();
    if (!name || name.length > 200 || !/^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$/.test(slug)
      || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
      this.error.set('Enter a tenant name, a valid lowercase slug, and a valid admin email.');
      return;
    }

    this.submitting.set(true);
    this.error.set('');
    this.success.set('');
    console.info('Tenant onboarding started', { slug, initialRoleCount: this.roles().length });
    try {
      await firstValueFrom(this.http.get<void>('/bff/csrf'));
      const tenant = await firstValueFrom(this.http.post<TenantCreated>('/api/v1/admin/tenants', {
        name,
        slug,
        externalId: this.externalId().trim() || null,
        initialRoles: this.roles().map((role) => ({
          name: role.name,
          description: role.description || null,
        })),
        initialAdmin: {
          email,
          roleNames: [...this.extraAdminRoles()],
        },
      }));
      console.info('Tenant onboarding completed', {
        tenantId: tenant.id, slug: tenant.slug, initialRoleCount: this.roles().length,
      });
      this.success.set(`Organization ${tenant.name} was created. An invitation was sent to the initial administrator.`);
      this.name.set('');
      this.slug.set('');
      this.externalId.set('');
      this.adminEmail.set('');
      this.roles.set([]);
      this.extraAdminRoles.set(new Set());
    } catch (error: unknown) {
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      console.warn('Tenant onboarding failed', { slug, status });
      this.error.set(this.errorMessage(error));
    } finally {
      this.submitting.set(false);
    }
  }

  private errorMessage(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'We could not create the organization. Please try again.';
    if (error.status === 400) return 'Check the organization details, role names, and administrator email.';
    if (error.status === 403) return 'Only platform administrators can onboard organizations.';
    if (error.status === 409) return 'That organization slug or role already conflicts with an existing record.';
    if (error.status === 502 || error.status === 503) {
      return 'Organization setup or invitation delivery failed. Check the details and try again.';
    }
    return 'We could not create the organization. Please try again.';
  }
}
