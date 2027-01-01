// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, inject, input, output, resource, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api, errorText } from '../core/api';
import { Note } from '../core/models';
import { Session } from '../core/session';
import { Status } from './status';

/** What people wrote about a run, and whether someone accepts its results. */
@Component({
  selector: 'app-run-notes',
  imports: [DatePipe, MatButton, Status],
  template: `
    @if (notes.hasValue()) {
      @for (n of notes.value(); track $index) {
        <article><p class="by">@if (n.kind !== 'NOTE') { <app-status [value]="n.kind" /> }<strong>{{ n.author }}</strong><span class="muted">{{ n.writtenAt + 'Z' | date }}</span></p>@if (n.body) { <p class="body">{{ n.body }}</p> }</article>
      } @empty { <p class="muted">No notes yet. Explain a movement here, or say what was checked.</p> }
    }
    @if (session.runs()) {
      <label>Add a note<textarea rows="3" maxlength="4000" [value]="text()" (input)="text.set($any($event.target).value)"></textarea></label>
      <div class="row">
        <button mat-stroked-button type="button" [disabled]="!text().trim() || busy()" (click)="write('NOTE')">Add note</button>
        @if (canDecide()) {
          <button mat-flat-button type="button" [disabled]="busy()" (click)="write('SIGNED_OFF')">Sign off</button>
          <button mat-button type="button" [disabled]="!text().trim() || busy()" title="Say why in the note" (click)="write('SENT_BACK')">Send back</button>
        } @else if (ended()) { <span class="muted">{{ privateRun() ? 'A private run cannot be signed off, because others cannot see it.' : 'Someone other than the person who ran it can sign it off.' }}</span> }
      </div>
    }
    @if (error()) { <p class="error" role="alert">{{ error() }}</p> }
  `,
  styles: `
    article { padding: 8px 0; border-bottom: 1px solid var(--mat-sys-outline-variant); } p { margin: 0; } .by { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; } .by strong { font-weight: 600; } .body { margin-top: 4px; white-space: pre-wrap; overflow-wrap: anywhere; max-width: 100ch; }
    label { display: block; margin: 12px 0 8px; max-width: 800px; } textarea { display: block; width: 100%; box-sizing: border-box; margin-top: 4px; padding: 8px 12px; font: inherit; color: inherit; border: 1px solid var(--mat-sys-outline); border-radius: 4px; background: var(--mat-sys-surface-container-lowest); }
  `,
})
export class RunNotes {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  readonly runId = input.required<string>();
  readonly canDecide = input(false);
  /** True once the run succeeded, so that a decision about it makes sense. */
  readonly ended = input(false);
  readonly privateRun = input(false);
  /** The run was signed off or sent back. */
  readonly decided = output();
  protected readonly notes = resource({ params: () => this.runId(), loader: ({ params }) => this.api.notes(params) });
  protected readonly text = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected async write(kind: Note['kind']): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.writeNote(this.runId(), kind, this.text().trim());
      this.text.set('');
      this.notes.reload();
      if (kind !== 'NOTE') {
        this.decided.emit();
      }
    } catch (e) {
      this.error.set(errorText(e));
    } finally {
      this.busy.set(false);
    }
  }
}
