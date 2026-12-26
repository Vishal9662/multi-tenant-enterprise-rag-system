import { Component, inject } from '@angular/core';
import { AuthSession } from '../../auth-session';

@Component({
  selector: 'app-welcome-page',
  templateUrl: './welcome-page.component.html',
  styleUrl: './welcome-page.component.scss',
})
export class WelcomePage {
  protected readonly session = inject(AuthSession);
}
