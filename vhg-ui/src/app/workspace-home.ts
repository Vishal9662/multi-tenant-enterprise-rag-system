import { Component, computed, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthSession } from './auth-session';

@Component({
  selector: 'app-workspace-home',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './workspace-home.html',
  styleUrl: './workspace-home.scss',
})
export class WorkspaceHome {
  protected readonly session = inject(AuthSession);
  protected readonly user = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated' ? state.user : null;
  });
  protected readonly isPlatformAdmin = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated'
      && state.user.platformRoles.includes('vhg-platform-admin');
  });
}
