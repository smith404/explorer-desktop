// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, linkedSignal, output, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api, errorText } from '../core/api';
import { Definition } from '../core/models';
import { parseItems } from '../shared/list-items';

/** Makes a shared list from typed values, without leaving the page. */
@Component({
  selector: 'app-new-list',
  imports: [MatButton],
  template: `
    @if (open()) {
      <fieldset>
        <label>Name of the list<input type="text" maxlength="100" [value]="name()" (input)="name.set($any($event.target).value)" /></label>
        <label>Choices, one on each line<textarea rows="5" [value]="text()" (input)="text.set($any($event.target).value)" placeholder="low, Low risk&#10;mid, Medium risk&#10;high, High risk"></textarea>
          <small>The first part goes into the query. After a comma, write what people see.</small></label>
        @if (error()) { <p class="error" role="alert">{{ error() }}</p> }
        <div><button mat-flat-button type="button" [disabled]="busy() || !name().trim() || !text().trim()" (click)="create()">Use these choices</button>
          <button mat-button type="button" (click)="open.set(false)">Cancel</button></div>
      </fieldset>
    } @else {
      <button mat-stroked-button type="button" (click)="open.set(true)">Type the choices here</button>
      @if (made()) { <p class="muted" role="status">“{{ made() }}” is ready to test. Before this tool goes to production, move the list there too, under Shared lists.</p> }
    }
  `,
  styles: `
    fieldset { display: flex; flex-direction: column; gap: 8px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; margin: 0; min-width: 0; }
    label { display: flex; flex-direction: column; gap: 4px; font: var(--mat-sys-label-medium); } p { margin: 8px 0 0; }
    input, textarea { width: 100%; box-sizing: border-box; padding: 6px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
  `,
})
export class NewList {
  private readonly api = inject(Api);
  readonly suggestion = input('');
  /** The name of the list that was made. */
  readonly created = output<string>();
  protected readonly open = signal(false);
  protected readonly busy = signal(false);
  protected readonly name = linkedSignal(() => this.suggestion());
  protected readonly text = signal('');
  protected readonly error = signal('');
  protected readonly made = signal('');

  protected async create(): Promise<void> {
    const name = this.name().trim();
    const definition: Definition = {
      schemaVersion: 1, inputs: [], steps: [], list: { items: parseItems(this.text()), valueColumn: null, labelColumn: null, groupColumn: null, refreshHours: null },
    };
    this.busy.set(true);
    this.error.set('');
    try {
      const { id } = await this.api.createTool(name, '', 'LIST');
      await this.api.saveDraft(id, await this.api.version(id, 1), definition);
      // Tools that are being built only see lists that are in test.
      await this.api.promote(id, 1, 'SANDBOX');
      this.open.set(false);
      this.text.set('');
      this.made.set(name);
      this.created.emit(name);
    } catch (e) {
      this.error.set(errorText(e));
    } finally {
      this.busy.set(false);
    }
  }
}
