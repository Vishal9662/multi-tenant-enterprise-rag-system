import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { AuthSession } from '../../auth-session';

@Component({
  selector: 'app-invitation-acceptance',
  imports: [FormsModule],
  templateUrl: './invitation-acceptance.component.html',
  styleUrl: './invitation-acceptance.component.scss',
})
export class InvitationAcceptance {
  readonly token = input.required<string>();
  protected readonly displayName = signal('');
  protected readonly password = signal('');
  protected readonly passwordConfirmation = signal('');
  protected readonly submitting = signal(false);
  protected readonly accepted = signal(false);
  protected readonly error = signal('');
  private readonly http = inject(HttpClient);
  private readonly session = inject(AuthSession);

  protected async accept(): Promise<void> {
    this.error.set('');
    if (!this.token()) {
      this.error.set('This invitation link is missing its token. Ask your administrator for a new link.');
      return;
    }
    if (this.password().length < 12) {
      this.error.set('Choose a password with at least 12 characters.');
      return;
    }
    if (this.password() !== this.passwordConfirmation()) {
      this.error.set('The passwords do not match.');
      return;
    }

    this.submitting.set(true);
    try {
      await firstValueFrom(this.http.get<void>('/bff/csrf'));
      await firstValueFrom(this.http.post('/api/v1/auth/invitations/accept', {
        token: this.token(),
        displayName: this.displayName(),
        password: this.password(),
      }));
      this.password.set('');
      this.passwordConfirmation.set('');
      this.accepted.set(true);
    } catch (cause) {
      this.error.set(cause instanceof HttpErrorResponse && cause.status === 410
        ? 'This invitation has expired. Ask your administrator for a new one.'
        : 'We could not accept this invitation. It may be invalid or already used. Ask your administrator for help.');
    } finally {
      this.submitting.set(false);
    }
  }

  protected signIn(): void {
    this.session.login();
  }
}
