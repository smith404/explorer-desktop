// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { booleanAttribute, Component, input, linkedSignal } from '@angular/core';
import { MatButton } from '@angular/material/button';

/** Copies the address of something, to send to someone else. The address gives nobody more rights than they have. */
@Component({
  selector: 'app-copy-link',
  imports: [MatButton],
  template: `@if (outlined()) { <button mat-stroked-button type="button" [title]="hint()" (click)="copy()">{{ text() }}</button> } @else { <button mat-button type="button" [title]="hint()" (click)="copy()">{{ text() }}</button> }`,
})
export class CopyLink {
  /** Address inside this application. */
  readonly path = input.required<string>();
  readonly hint = input('');
  readonly outlined = input(false, { transform: booleanAttribute });
  /** What the button says, until the address changes. */
  protected readonly text = linkedSignal({ source: this.path, computation: () => 'Copy link' });

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(location.origin + this.path());
      this.text.set('Link copied');
    } catch {
      this.text.set('Copy the address of this page instead');
    }
  }
}
