// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, input } from '@angular/core';

const TONES: Record<string, string> = {
  SUCCEEDED: 'good', LIVE: 'good', PUBLISHED: 'good', CHANGED: 'busy', FAILED: 'bad', CANCELLED: 'bad', RUNNING: 'busy', SANDBOX: 'busy', CANCELLING: 'busy',
  PASSED: 'good', WARNING: 'busy', UNKNOWN: 'busy', BREACHED: 'bad', SIGNED_OFF: 'good', SENT_BACK: 'bad',
};

/** Statuses in the words that people use for them. */
const NAMES: Record<string, string> = {
  DRAFT: 'Development', SANDBOX: 'Test', LIVE: 'Production', RETIRED: 'Replaced',
  PASSED: 'Within limits', WARNING: 'Close to a limit', UNKNOWN: 'Not fully checked', BREACHED: 'Limit breached', SIGNED_OFF: 'Signed off', PRIVATE: 'Private', SENT_BACK: 'Sent back',
};

/** A small coloured label for a status or stage. */
@Component({
  selector: 'app-status',
  template: `<span [class]="tone()">{{ shown() }}</span>`,
  styles: `
    span { font: var(--mat-sys-label-medium); padding: 2px 8px; border-radius: 8px; white-space: nowrap; background: var(--mat-sys-surface-container-high); }
    .good { background: light-dark(#d3f0d8, #1d4a28); }
    .bad { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
    .busy { background: light-dark(#fdecc4, #574214); }
  `,
})
export class Status {
  readonly value = input.required<string>();
  /** What it says, if that is not the value itself. */
  readonly text = input('');
  protected readonly tone = computed(() => TONES[this.value()] ?? '');
  protected readonly shown = computed(() => this.text() || NAMES[this.value()] || this.value().charAt(0) + this.value().slice(1).toLowerCase());
}
