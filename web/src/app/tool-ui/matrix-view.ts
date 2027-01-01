// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, output, resource } from '@angular/core';
import { Api, errorText } from '../core/api';
import { Filter, Pick, WidgetOptions } from '../core/models';
import { formatNumber } from '../shared/cells';
import { chartQuery, matrix, text } from './chart-options';

/** Shading never gets so strong that the number on it is hard to read. */
const STRONGEST = 55;

/** A pivot table, or a heatmap, which is the same table with stronger colours for larger values. */
@Component({
  selector: 'app-matrix',
  template: `
    @if (!query()) { <p class="muted">Choose the columns to show.</p> }
    @else if (data.error()) { <p class="error" role="alert">{{ describe(data.error()) }}</p> }
    @else if (table(); as t) {
      @if (data.value()?.ignored?.length) { <p class="muted">Not filtered by {{ data.value()?.ignored?.join(', ') }}</p> }
      @if (!t.rows.length) { <p class="muted">There is nothing to show.</p> } @else {
        <table [attr.aria-label]="label()">
          <thead><tr><th scope="col">{{ options().x }}</th>
            @for (c of t.columns; track c) { <th scope="col" class="number">@if (clickable() && options().split) { <button type="button" [attr.aria-pressed]="isSelected(options().split, c)" (click)="choose($event, null, c)">{{ c }}</button> } @else { {{ c }} }</th> }
            @if (across()) { <th scope="col" class="number">Total</th> }</tr></thead>
          <tbody>@for (row of t.rows; track row.name) {
            <tr><th scope="row">@if (clickable()) { <button type="button" [attr.aria-pressed]="isSelected(options().x, row.name)" (click)="choose($event, row.name, null)">{{ row.name }}</button> } @else { {{ row.name }} }</th>
              @for (value of row.cells; track $index) { <td [style.background]="shade(value, t.largest)">{{ value === null ? '' : format(value, options().decimals) }}</td> }
              @if (across()) { <td class="total">{{ format(row.total, options().decimals) }}</td> }</tr> }</tbody>
          @if (down() && t.totals; as totals) {
            <tfoot><tr><th scope="row">Total</th>@for (value of totals; track $index) { <td>{{ format(value, options().decimals) }}</td> }
              @if (across()) { <td>{{ format(sum(totals), options().decimals) }}</td> }</tr></tfoot>
          }
        </table>
      }
      @if ((data.value()?.total ?? 0) > (data.value()?.rows?.length ?? 0)) { <p class="muted">Only the first {{ data.value()?.rows?.length }} groups are shown.</p> }
    }
  `,
  styles: `
    :host { display: block; height: 100%; overflow: auto; } p { margin: 4px 0; }
    table { border-collapse: separate; border-spacing: 0; font-variant-numeric: tabular-nums; }
    th, td { padding: 6px 12px; border-bottom: 1px solid var(--mat-sys-outline-variant); text-align: right; white-space: nowrap; font-weight: 400; }
    th { background: var(--mat-sys-surface-container-lowest); font-weight: 600; } th:first-child { position: sticky; left: 0; z-index: 1; text-align: left; }
    thead th { position: sticky; top: 0; } thead th:first-child { z-index: 2; } tfoot td, .total { font-weight: 600; }
    button { all: unset; cursor: pointer; color: var(--mat-sys-primary); text-decoration: underline; } button[aria-pressed='true'] { text-decoration-thickness: 2px; font-weight: 700; } button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
  `,
})
export class MatrixView {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  readonly options = input.required<WidgetOptions>();
  readonly label = input('Table');
  readonly filters = input<Filter[]>([]);
  readonly clickable = input(false);
  /** What was clicked in this table. */
  readonly selected = input<Filter[]>([]);
  readonly pick = output<Pick>();
  protected readonly describe = errorText;
  protected readonly format = formatNumber;
  protected readonly query = computed(() => chartQuery(this.options()), { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  protected readonly data = resource({
    params: () => {
      const query = this.query();
      return query ? { run: this.runId(), step: this.stepId(), query, filters: this.filters() } : undefined;
    },
    loader: ({ params }) => this.api.summary(params.run, params.step, params.query.by, params.query.measures, params.filters),
  });
  protected readonly table = computed(() => (this.data.hasValue() ? matrix(this.data.value(), this.options()) : undefined));
  private readonly pivot = computed(() => this.options().kind === 'pivot');
  protected readonly down = computed(() => this.pivot());
  protected readonly across = computed(() => this.pivot() && !!this.options().split && !!this.table()?.totals);

  protected readonly sum = (values: (number | null)[]): number => values.reduce((all: number, v) => all + (v ?? 0), 0);

  /** One colour for values above zero and another below it, stronger the further away. */
  protected shade(value: number | null, largest: number): string | null {
    return this.pivot() || !value || !largest ? null
      : `color-mix(in srgb, light-dark(${value > 0 ? '#257de0, #338ced' : '#f47230, #e76624'}) ${Math.round((Math.abs(value) / largest) * STRONGEST)}%, transparent)`;
  }

  protected isSelected(column: string | undefined, name: string): boolean {
    return this.selected().some((s) => s.column === column && s.values.some((v) => text(v) === name));
  }

  /** Reports the value behind a name down the side or across the top. */
  protected choose(event: MouseEvent, row: string | null, column: string | null): void {
    const { x = '', split = '' } = this.options();
    const position = row === null ? 1 : 0;
    const found = (this.data.hasValue() ? this.data.value().rows : []).find((r) => text(r[position]) === (row ?? column))?.[position];
    this.pick.emit({ picked: [{ column: position ? split : x, value: found === null || found === undefined ? null : String(found) }], add: event.ctrlKey || event.metaKey || event.shiftKey });
  }
}
