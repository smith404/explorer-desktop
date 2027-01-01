// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, DestroyRef, effect, ElementRef, inject, input, output, resource, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { BarChart, CandlestickChart, LineChart, PieChart, ScatterChart, TreemapChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import * as echarts from 'echarts/core';
import { SVGRenderer } from 'echarts/renderers';
import { Api, errorText } from '../core/api';
import { Filter, Pick, WidgetOptions } from '../core/models';
import { formatNumber } from '../shared/cells';
import { chartData, chartOption, chartQuery, text } from './chart-options';

echarts.use([BarChart, CandlestickChart, LineChart, PieChart, ScatterChart, TreemapChart, GridComponent, LegendComponent, TooltipComponent, SVGRenderer]);

/** Draws a step's result. The server does the calculating, so the chart covers every row. */
@Component({
  selector: 'app-chart',
  imports: [MatButton],
  template: `
    @if (!query()) { <p class="muted">Choose the columns to chart.</p> }
    @else if (data().error()) { <p class="error" role="alert">{{ describe(data().error()) }}</p> }
    @else if (page(); as page) {
      <div class="top">
        <span class="muted">@if (page.ignored?.length) { Not filtered by {{ page.ignored?.join(', ') }} }</span>
        <button mat-button type="button" (click)="table.set(!table())">{{ table() ? 'Show chart' : 'Show table' }}</button>
      </div>
      @if (table()) {
        <div class="table"><table class="data">
          <thead><tr>@for (h of headings(); track $index) { <th scope="col">{{ h }}</th> }</tr></thead>
          <tbody>@for (row of page.rows; track $index) { <tr>@for (v of row; track $index) { <td>
              @if ($index < groups() && clickable()) {
                <button type="button" class="pick" [attr.aria-pressed]="isSelected(headings()[$index], v)" (click)="choose([$index], [v], $event)">{{ v ?? '(blank)' }}</button>
              } @else { {{ $index < groups() ? (v ?? '(blank)') : format(v) }} }
            </td> }</tr> }</tbody>
        </table></div>
      } @else if (!page.rows.length) { <p class="muted">There is nothing to chart.</p> }
      @if (options().kind === 'treemap' && negative()) { <p class="muted">Values below zero are only in the table.</p> }
      @if (page.total > page.rows.length) { <p class="muted">Only the first {{ page.rows.length }} groups are shown.</p> }
    }
    <div #host class="chart" role="img" [attr.aria-label]="label()" [hidden]="table() || !page()?.rows?.length"></div>
  `,
  styles: `
    :host { display: flex; flex-direction: column; height: 100%; min-height: 0; position: relative; }
    .chart { flex: 1; min-height: 0; overflow: hidden; }
    .chart[hidden] { display: none; }
    .table { overflow: auto; min-height: 0; }
    .top { display: flex; flex: none; align-items: center; justify-content: space-between; gap: 8px; }
    p { margin: 4px 0; }
    .pick { all: unset; cursor: pointer; color: var(--mat-sys-primary); text-decoration: underline; }
    .pick[aria-pressed='true'] { font-weight: 600; text-decoration-thickness: 2px; }
    .pick:focus-visible { outline: 2px solid var(--mat-sys-primary); }
  `,
})
export class ChartView {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  readonly options = input.required<WidgetOptions>();
  readonly label = input('Chart');
  readonly filters = input<Filter[]>([]);
  readonly clickable = input(false);
  /** What was clicked in this chart. */
  readonly selected = input<Filter[]>([]);
  readonly pick = output<Pick>();
  private readonly host = viewChild.required<ElementRef<HTMLElement>>('host');
  protected readonly table = signal(false);
  private readonly dark = signal(false);
  protected readonly describe = errorText;
  protected readonly format = formatNumber;

  protected readonly query = computed(() => chartQuery(this.options()), { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  /** Every group, which decides the colours. */
  private readonly whole = resource({
    params: () => {
      const query = this.query();
      return query ? { run: this.runId(), step: this.stepId(), query } : undefined;
    },
    loader: ({ params }) => this.api.summary(params.run, params.step, params.query.by, params.query.measures),
  });
  private readonly filtered = resource({
    params: () => {
      const query = this.query();
      return query && this.filters().length ? { run: this.runId(), step: this.stepId(), query, filters: this.filters() } : undefined;
    },
    loader: ({ params }) => this.api.summary(params.run, params.step, params.query.by, params.query.measures, params.filters),
  });
  protected readonly data = computed(() => (this.filters().length ? this.filtered : this.whole));
  protected readonly page = computed(() => {
    const data = this.data();
    return data.hasValue() ? data.value() : undefined;
  });
  protected readonly negative = computed(() => this.page()?.rows.some((r) => Number(r.at(-1) ?? 0) < 0));
  protected readonly groups = computed(() => this.query()?.by.length ?? 0);
  protected readonly headings = computed(() => [...(this.query()?.by ?? []), ...(this.query()?.measures ?? []).map((m) => m.slice(m.indexOf(':') + 1))]);

  constructor() {
    let chart: echarts.ECharts | undefined;
    const scheme = globalThis.matchMedia?.('(prefers-color-scheme: dark)');
    this.dark.set(scheme?.matches ?? false);
    const themeChanged = (e: MediaQueryListEvent) => this.dark.set(e.matches);
    scheme?.addEventListener('change', themeChanged);
    const resized = new ResizeObserver(() => chart?.resize());
    effect(() => {
      const page = this.page();
      const element = this.host().nativeElement;
      if (page?.rows.length && !this.table()) {
        // Showing the element again takes effect after this runs, so the chart is drawn in the next frame.
        const option = chartOption(page, this.options(), this.dark(), this.whole.hasValue() ? this.whole.value() : page, this.selected());
        setTimeout(() => {
          if (!chart && element.isConnected) {
            chart = echarts.init(element, undefined, { renderer: 'svg', width: element.clientWidth || 600, height: element.clientHeight || 300 });
            resized.observe(element);
            this.listen(chart);
          }
          chart?.setOption(option, true);
          chart?.resize();
        });
      }
    });
    inject(DestroyRef).onDestroy(() => {
      scheme?.removeEventListener('change', themeChanged);
      resized.disconnect();
      chart?.dispose();
    });
  }

  protected isSelected(column: string | undefined, value: unknown): boolean {
    return this.selected().some((s) => s.column === column && s.values.some((v) => text(v) === text(value)));
  }

  /** Reports values of the grouping columns at these positions. */
  protected choose(positions: number[], values: unknown[], event: { ctrlKey?: boolean; metaKey?: boolean; shiftKey?: boolean } | undefined): void {
    const picked = positions.map((p, i) => ({ column: this.headings()[p] ?? '', value: values[i] === null || values[i] === undefined ? null : String(values[i]) }));
    this.pick.emit({ picked, add: !!(event?.ctrlKey ?? false) || !!(event?.metaKey ?? false) || !!(event?.shiftKey ?? false) });
  }

  /** The value behind a name on the chart, or undefined for one that stands for several, such as "Other". */
  private behind(position: number, name: string): string | number | boolean | null | undefined {
    return this.page()?.rows.find((r) => text(r[position]) === name)?.[position];
  }

  /** @param series name of the series that was clicked, if any */
  private clicked(category: string, series: string | undefined, event: MouseEvent | undefined): void {
    const positions = this.options().split && series !== undefined ? [0, 1] : [0];
    const values = positions.map((p) => this.behind(p, p ? (series ?? '') : category));
    if (this.clickable() && !values.includes(undefined)) {
      this.choose(positions, values, event);
    }
  }

  private listen(chart: echarts.ECharts): void {
    chart.on('click', (params) => {
      const event = (params.event as { event?: MouseEvent } | undefined)?.event;
      const scatter = this.options().kind === 'scatter';
      this.clicked(scatter ? String((params.value as number[])[0]) : params.name, this.options().kind === 'treemap' ? (params.data as { group?: string }).group : params.seriesName, event);
    });
    // The space around a bar or point belongs to it too, which makes small ones easy to click.
    chart.getZr().on('click', (e) => {
      const kind = this.options().kind ?? 'bar';
      const point = [e.offsetX, e.offsetY];
      if (e.target || ['pie', 'scatter', 'treemap'].includes(kind) || !chart.containPixel('grid', point)) {
        return;
      }
      const axis = kind === 'bar' && this.options().horizontal ? 'yAxis' : 'xAxis';
      const index = Number(chart.convertFromPixel({ [`${axis}Index`]: 0 }, point[axis === 'xAxis' ? 0 : 1] ?? 0));
      const page = this.page();
      const names = page ? chartData(page, this.options()).categories : [];
      this.clicked(names[Math.round(index)] ?? '', undefined, e.event as unknown as MouseEvent);
    });
  }
}
