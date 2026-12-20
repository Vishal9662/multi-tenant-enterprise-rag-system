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
