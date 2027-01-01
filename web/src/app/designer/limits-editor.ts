// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, resource } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api } from '../core/api';
import { Calculation, LimitSpec } from '../core/models';
import { givesRows } from '../flow/step-types';
import { DesignState } from './design-state';
import { RetentionEditor } from './retention-editor';

/** What every run of the tool is checked against: risk limits, or simple tests of the data such as a least number of rows. */
@Component({
  selector: 'app-limits-editor',
  imports: [MatButton, RetentionEditor],
  template: `
    <p class="muted">Every run is checked against these. People see at once what is past a limit, on the page, in the list of runs and in the message that a run has finished. Use them for risk limits, or to test the data, such as at least 1 row.</p>
    <datalist id="limit-columns">@for (c of columns(); track c) { <option [value]="c"></option> }</datalist>
    @for (limit of limits(); track $index; let i = $index) {
      <fieldset [disabled]="readOnly()">
        <legend>{{ limit.name || 'New limit' }}</legend>
        <label class="wide">Name<input type="text" maxlength="100" [value]="limit.name" (input)="set(i, { name: text($event) }, 'name')" /></label>
        <label>Result of<select (change)="set(i, { step: text($event) })">@for (s of steps(); track s) { <option [value]="s" [selected]="s === limit.step">{{ s }}</option> }</select></label>
        <label>Value<select (change)="set(i, { calculation: $any(text($event)) })">@for (c of calculations; track c.id) { <option [value]="c.id" [selected]="c.id === limit.calculation">{{ c.name }}</option> }</select></label>
        <label>of column<input type="text" list="limit-columns" [value]="limit.column" (input)="set(i, { column: text($event) }, 'column')" /></label>
        <label>for each<input type="text" list="limit-columns" placeholder="All rows together" [value]="limit.by ?? ''" (input)="set(i, { by: text($event) || null }, 'by')" /></label>
        <label>must be<select (change)="set(i, { rule: $any(text($event)) })"><option value="AT_MOST" [selected]="limit.rule === 'AT_MOST'">at most</option><option value="AT_LEAST" [selected]="limit.rule === 'AT_LEAST'">at least</option></select></label>
        <label class="short">Limit<input type="number" step="any" [value]="limit.limit" (change)="set(i, { limit: number($event) ?? 0 }, 'limit')" /></label>
        <label class="short">Warn from<input type="number" step="any" [value]="limit.warning" (change)="set(i, { warning: number($event) }, 'warning')" /></label>
        @if (!readOnly()) { <button mat-button type="button" [attr.aria-label]="'Remove ' + (limit.name || 'new limit')" (click)="remove(i)">Remove</button> }
      </fieldset>
    }
    @if (!readOnly()) { <button mat-stroked-button type="button" [disabled]="!steps().length" (click)="add()">Add a limit</button> }
    @if (!steps().length) { <span class="muted"> Add a step first.</span> }
    <h3>Who can see runs</h3>
    <label class="check"><input type="checkbox" [disabled]="readOnly()" [checked]="privateAllowed()" (change)="design.allowPrivateRuns($any($event.target).checked)" />People can make their own runs private</label>
    <p class="muted">Turn this off if others must always be able to see every run, such as when these limits are official. A private run cannot be signed off.</p>
    <app-retention-editor [readOnly]="readOnly()" />
  `,
  styles: `
    p { margin: 0 0 8px; max-width: 110ch; }
    fieldset { display: flex; flex-wrap: wrap; align-items: end; gap: 8px 12px; margin: 0 0 10px; padding: 4px 12px 10px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; } legend { padding: 0 4px; font: var(--mat-sys-title-small); }
    label { display: flex; flex-direction: column; gap: 2px; width: 150px; font: var(--mat-sys-body-small); } .wide { width: 220px; } .short { width: 110px; }
    h3 { margin: 16px 0 4px; font: var(--mat-sys-title-small); } .check { flex-direction: row; align-items: center; gap: 8px; width: auto; margin-bottom: 4px; font: var(--mat-sys-body-medium); }
    input:not([type='checkbox']), select { box-sizing: border-box; width: 100%; height: 34px; padding: 4px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
  `,
})
export class LimitsEditor {
  protected readonly design = inject(DesignState);
  private readonly api = inject(Api);
  readonly readOnly = input(false);
  /** A finished run, which shows what columns there are. */
  readonly runId = input<string | null>(null);
  protected readonly limits = computed(() => this.design.definition()?.limits ?? []);
  protected readonly privateAllowed = computed(() => this.design.definition()?.privateRuns !== false);
  protected readonly steps = computed(() => (this.design.definition()?.steps ?? []).filter(givesRows).map((s) => s.id));
  protected readonly calculations: { id: Calculation; name: string }[] = [
    { id: 'SUM', name: 'Total' }, { id: 'AVERAGE', name: 'Average' }, { id: 'MIN', name: 'Lowest' }, { id: 'MAX', name: 'Highest' }, { id: 'COUNT', name: 'Number of values' }, { id: 'DISTINCT', name: 'Number of different values' },
  ];
  private readonly used = computed(() => [...new Set(this.limits().map((l) => l.step))], { equal: (a, b) => a.join() === b.join() });
  private readonly known = resource({
    params: () => {
      const run = this.runId();
      return run && this.used().length ? { run, steps: this.used() } : undefined;
    },
    loader: async ({ params }) => {
      const pages = await Promise.all(params.steps.map((s) => this.api.rows(params.run, s, { offset: 0, limit: 1, sort: null, descending: false, search: '' }).catch(() => null)));
      return [...new Set(pages.flatMap((p) => p?.columns.map((c) => c.name) ?? []))];
    },
  });
  protected readonly columns = computed(() => (this.known.hasValue() ? this.known.value() : []));

  protected text(event: Event): string {
    return (event.target as HTMLInputElement).value;
  }

  protected number(event: Event): number | null {
    return this.text(event) === '' ? null : Number(this.text(event));
  }

  /** @param typing the field that is being typed in, so that undo takes back a word and not a letter */
  protected set(index: number, change: Partial<LimitSpec>, typing?: string): void {
    this.design.setLimits((all) => Object.assign(all[index] ?? {}, change), typing ? `limit ${index} ${typing}` : null);
  }

  protected add(): void {
    this.design.setLimits((all) => all.push({ name: '', step: this.steps().at(-1) ?? '', by: null, calculation: 'SUM', column: '', rule: 'AT_MOST', limit: 0, warning: null }));
  }

  protected remove(index: number): void {
    this.design.setLimits((all) => all.splice(index, 1));
  }
}
