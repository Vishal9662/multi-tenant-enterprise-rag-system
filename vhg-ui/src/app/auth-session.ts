import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export interface Membership {
  membershipId: string;
  tenantId: string;
  status: 'ACTIVE' | 'INVITED' | 'DISABLED' | string;
  roles: string[];
}

export interface AuthenticatedUser {
  userId: string;
  email: string;
  displayName: string;
  emailVerified: boolean;
  platformRoles: string[];
  memberships: Membership[];
  activeTenantId: string | null;
  activeTenantRoles: string[];
}

export type SessionState =
  | { status: 'loading' }
  | { status: 'anonymous' }
  | { status: 'authenticated'; user: AuthenticatedUser }
  | { status: 'unavailable' };

@Injectable({ providedIn: 'root' })
export class AuthSession {
  private readonly http = inject(HttpClient);
  readonly state = signal<SessionState>({ status: 'loading' });

  async restore(): Promise<void> {
    try {
      await firstValueFrom(this.http.get<void>('/bff/csrf'));
      const user = await firstValueFrom(this.http.get<AuthenticatedUser>('/api/v1/auth/me'));
      this.state.set({ status: 'authenticated', user });
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        this.state.set({ status: 'anonymous' });
        return;
      }
      this.state.set({ status: 'unavailable' });
    }
  }

  /**
   * Persists the selected tenant server-side in auth-service, then refreshes the BFF access token
   * so the next tenant-scoped request carries the selected tenant_id/tenant_roles claims. The
   * selection is never supplied by a client header.
   */
  async selectTenant(tenantId: string): Promise<void> {
    console.info('Tenant selection started', { tenantId });
    try {
      await firstValueFrom(this.http.get<void>('/bff/csrf'));
      const user = await firstValueFrom(this.http.put<AuthenticatedUser>('/api/v1/auth/me/tenant', {
        tenantId,
      }));
      this.state.set({ status: 'authenticated', user });
      await firstValueFrom(this.http.post<void>('/bff/refresh', {}));
      console.info('Tenant selection completed', {
        tenantId,
        roleCount: user.activeTenantRoles.length,
      });
    } catch (error) {
      console.warn('Tenant selection failed', {
        tenantId,
        status: error instanceof HttpErrorResponse ? error.status : null,
      });
      throw error;
    }
  }

  login(): void {
    window.location.assign('/oauth2/authorization/vhg');
  }

  async logout(): Promise<void> {
    try {
      await firstValueFrom(this.http.post<void>('/bff/logout', {}));
      this.state.set({ status: 'anonymous' });
    } catch {
      this.state.set({ status: 'unavailable' });
    }
  }
}
