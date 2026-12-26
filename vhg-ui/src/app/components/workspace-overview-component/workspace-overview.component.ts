import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthSession } from '../../auth-session';

@Component({
  selector: 'app-workspace-overview',
  imports: [RouterLink],
  templateUrl: './workspace-overview.component.html',
  styleUrl: './workspace-overview.component.scss',
})
export class WorkspaceOverview {
  private readonly session = inject(AuthSession);
  protected readonly user = computed(() => {
    const state = this.session.state();
    return state.status === 'authenticated' ? state.user : null;
  });
}
