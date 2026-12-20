import { Component, inject, OnInit } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { AuthSession } from './auth-session';
import { WelcomePage } from './welcome-page';
import { InvitationAcceptance } from './invitation-acceptance';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, WelcomePage, InvitationAcceptance],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App implements OnInit {
  protected readonly session = inject(AuthSession);
  protected readonly invitationPage = window.location.pathname === '/invite';
  protected readonly invitationToken = new URLSearchParams(window.location.search).get('token') ?? '';

  constructor() {
    if (this.invitationPage && this.invitationToken) {
      window.history.replaceState({}, '', '/invite');
    }
  }

  ngOnInit(): void {
    if (!this.invitationPage) void this.session.restore();
  }
}
