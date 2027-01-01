// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, resource } from '@angular/core';
import { Api, errorText } from '../core/api';
import { Filter, WidgetOptions } from '../core/models';
import { formatNumber } from '../shared/cells';

/** One headline figure calculated from a step's result. */
@Component({
  selector: 'app-figure',
  template: `
    @if (!measure()) { <p class="muted">Choose a column.</p> }
    @else if (data.error()) { <p class="error" role="alert">{{ describe(data.error()) }}</p> }
    @else { <strong>{{ options().prefix }}{{ text() }}{{ options().suffix }}</strong> }
    @if (bar(); as b) {
      <span class="bar" role="meter" [attr.aria-label]="'Share of the limit'" [attr.aria-valuemin]="options().low ?? 0" [attr.aria-valuemax]="options().high" [attr.aria-valuenow]="b.value"><span [class.alarm]="b.alarm" [style.width.%]="b.share"></span></span>
      <span class="muted">{{ b.alarm ? 'Warning: ' : '' }}{{ b.percent }}% of {{ options().prefix }}{{ limit(options().high, options().decimals) }}{{ options().suffix }}</span>
    }
    @if (ignored(); as names) { <span class="muted">Not filtered by {{ names }}</span> }
  `,
  styles: `
    :host { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; height: 100%; }
    .bar { flex: 1 0 100%; height: 12px; border-radius: 6px; overflow: hidden; background: var(--mat-sys-surface-container-high); } .bar span { display: block; height: 100%; border-radius: 6px; background: var(--mat-sys-primary); } .bar .alarm { background: var(--mat-sys-error); }
    strong { font: var(--mat-sys-headline-medium); font-variant-numeric: tabular-nums; white-space: nowrap; }
  `,
})
export class FigureView {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  readonly options = input.required<WidgetOptions>();
  readonly filters = input<Filter[]>([]);
  protected readonly describe = errorText;
  protected readonly measure = computed(() => (this.options().column ? `${this.options().calculation ?? 'SUM'}:${this.options().column}` : ''));
  protected readonly data = resource({
    params: () => (this.measure() ? { run: this.runId(), step: this.stepId(), measure: this.measure(), filters: this.filters() } : undefined),
    loader: ({ params }) => this.api.summary(params.run, params.step, [], [params.measure], params.filters),
  });
  protected readonly ignored = computed(() => (this.data.hasValue() ? (this.data.value().ignored ?? []).join(', ') : ''));
  protected readonly limit = formatNumber;
  /** How far the figure is along its limit. */
  protected readonly bar = computed(() => {
    const { low = 0, high, alert } = this.options();
    const value = this.data.hasValue() ? Number(this.data.value().rows[0]?.[0] ?? Number.NaN) : Number.NaN;
    if (high === undefined || high <= low || Number.isNaN(value)) {
      return null;
    }
    const percent = Math.round(((value - low) / (high - low)) * 100);
    return { value, percent, share: Math.min(100, Math.max(0, percent)), alarm: value >= (alert ?? high) };
  });
  protected readonly text = computed(() => {
    const value = this.data.hasValue() ? this.data.value().rows[0]?.[0] : undefined;
    // The lowest or highest value of a column can be a date or a word.
    return typeof value === 'string' && Number.isNaN(Number(value)) ? value : this.data.isLoading() ? '…' : formatNumber(value, this.options().decimals);
  });
}
