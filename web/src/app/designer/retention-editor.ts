// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, signal } from '@angular/core';
import { DesignState } from './design-state';

/** Years include the leap days that they can have. */
const PERIODS = [
  { days: 30, name: '30 days' }, { days: 90, name: '90 days' }, { days: 366, name: '1 year' }, { days: 1096, name: '3 years' },
  { days: 1827, name: '5 years' }, { days: 2557, name: '7 years' }, { days: 3653, name: '10 years' },
];

/** How long the results of a tool are kept, and whether anyone may change them. */
@Component({
  selector: 'app-retention-editor',
  template: `
    <h3>How long results are kept</h3>
    <div class="row">
      <label>Delete results after<select [disabled]="readOnly()" (change)="choose($any($event.target).value)">
        @if (!days() && !other()) { <option value="" selected>Choose…</option> }
        @for (p of periods; track p.days) { <option [value]="p.days" [selected]="!other() && p.days === days()">{{ p.name }}</option> }
        <option value="other" [selected]="other()">Another time</option>
      </select></label>
      @if (other()) { <label>Days<input type="number" min="1" max="36525" step="1" [disabled]="readOnly()" [value]="days()" (input)="type($any($event.target).value)" /></label> }
    </div>
    <p class="muted">Counted from the end of each run. Who ran it, with which choices and which queries, is kept after that. Results of tests are deleted after 90 days at the latest.</p>
    <label class="check"><input type="checkbox" [disabled]="readOnly()" [checked]="!!retention()?.locked" (change)="design.setRetention({ locked: $any($event.target).checked })" />Nobody can change or delete results before then</label>
    <p class="muted">For runs in production. Use it where results are evidence, such as for an audit. Nobody can undo it for a run that has ended, not even an administrator, so choose the time with care. These runs always read their data again.</p>
  `,
  styles: `
    h3 { margin: 16px 0 4px; font: var(--mat-sys-title-small); } p { margin: 0 0 8px; max-width: 110ch; } .row { display: flex; gap: 12px; margin-bottom: 4px; }
    label { display: flex; flex-direction: column; gap: 2px; width: 170px; font: var(--mat-sys-body-small); } .check { flex-direction: row; align-items: center; gap: 8px; width: auto; margin-bottom: 4px; font: var(--mat-sys-body-medium); }
    input:not([type='checkbox']), select { box-sizing: border-box; width: 100%; height: 34px; padding: 4px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
  `,
})
export class RetentionEditor {
  protected readonly design = inject(DesignState);
  readonly readOnly = input(false);
  protected readonly periods = PERIODS;
  protected readonly retention = computed(() => this.design.definition()?.retention);
  protected readonly days = computed(() => this.retention()?.days ?? null);
  private readonly typing = signal(false);
  protected readonly other = computed(() => this.typing() || (!!this.days() && !PERIODS.some((p) => p.days === this.days())));

  protected choose(value: string): void {
    this.typing.set(value === 'other');
    if (value !== 'other') {
      this.design.setRetention({ days: Number(value) || null });
    }
  }

  protected type(value: string): void {
    this.design.setRetention({ days: value === '' ? null : Math.trunc(Number(value)) }, 'retention days');
  }
}
