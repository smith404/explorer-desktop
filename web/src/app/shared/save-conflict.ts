// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, input, output } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Stage } from '../core/models';

const SINCE: Record<Stage, string> = {
  DRAFT: 'was changed by someone else, or in another window,', SANDBOX: 'was moved to test', LIVE: 'was moved to production', RETIRED: 'was replaced', CANCELLED: 'was cancelled',
};

/** Asks what to do with changes that cannot be saved, because the version has changed since it was opened. */
@Component({
  selector: 'app-save-conflict',
  imports: [MatButton],
  template: `
    <div class="notice" role="alert" data-tour-id="save-conflict">
      <span>Version {{ theirs().version }} {{ since() }} after you opened it. <strong>Your changes are not saved yet.</strong></span>
      <button mat-stroked-button type="button" (click)="downloaded.emit()">Download mine</button>
      <button mat-stroked-button type="button" (click)="load()">{{ draft() ? 'Load theirs' : 'Show that version' }}</button>
      <button mat-flat-button type="button" (click)="replace()">{{ draft() ? 'Replace theirs with mine' : 'Save mine as a new version' }}</button>
    </div>
  `,
})
export class SaveConflict {
  readonly theirs = input.required<{ version: number; stage: Stage }>();
  /** What people call it when the version goes to its readers or users. */
  readonly released = input(SINCE.LIVE);
  readonly downloaded = output();
  /** The changes made here are given up. */
  readonly loaded = output();
  /** The changes made here win. */
  readonly kept = output();
  protected readonly draft = computed(() => this.theirs().stage === 'DRAFT');
  protected readonly since = computed(() => (this.theirs().stage === 'LIVE' ? this.released() : SINCE[this.theirs().stage]));

  protected load(): void {
    if (confirm('Give up your changes? Download them first if you may need them.')) {
      this.loaded.emit();
    }
  }

  protected replace(): void {
    if (!this.draft() || confirm('Replace what the other person saved? Their changes are lost.')) {
      this.kept.emit();
    }
  }
}
