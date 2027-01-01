// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, input, linkedSignal, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatProgressBar } from '@angular/material/progress-bar';
import { MatOption, MatSelect } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { display, numeric } from '../shared/cells';
import { Crumb, PageHeader } from '../shared/page-header';
import { changedInputs } from '../shared/run-inputs';

const FIRST_ROW = { offset: 0, limit: 1, sort: null, descending: false, search: '' };

/** Shows what differs between a run and an earlier run of the same tool. */
@Component({
  selector: 'app-compare',
  imports: [DatePipe, DecimalPipe, FormsModule, MatCheckbox, MatFormField, MatLabel, MatOption, MatProgressBar, MatSelect, PageHeader, RouterLink],
  template: `
    <app-page-header [title]="'Compare runs' + (now() ? ' of ' + now()?.run?.toolName : '')" [crumbs]="crumbs()" />
    @if (problem()) { <p class="notice problem" role="alert">{{ problem() }}</p> }
    @if (now(); as d) {
      <div class="panel"><p class="muted">Shows how <a [routerLink]="['/runs', id()]">the run by {{ d.run.requestedBy }} at {{ d.run.requestedAt + 'Z' | date }}</a> differs from the run chosen here.</p>
      @if (others.hasValue() && !others.value().length) { <p>There is no other finished run of this tool to compare with.</p> }
      @else {
        <mat-form-field class="wide">
          <mat-label>Compare with</mat-label>
          <mat-select [ngModel]="since()" (ngModelChange)="choose($event)">
            @for (run of others.value() ?? []; track run.id) {
              <mat-option [value]="run.id">{{ run.requestedAt + 'Z' | date }}, {{ run.requestedBy }}, version {{ run.version }} on {{ run.environment === 'LIVE' ? 'production' : 'test' }} data</mat-option>
            }
          </mat-select>
        </mat-form-field>
      }</div>
    }
    @if (before(); as old) {
      <div class="panel"><h2>Choices</h2>
      @if (choices().length) {
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th scope="col">Choice</th><th scope="col">Before</th><th scope="col">After</th></tr></thead>
            <tbody>@for (c of choices(); track c.name) { <tr><td>{{ c.name }}</td><td>{{ c.before }}</td><td>{{ c.after }}</td></tr> }</tbody>
          </table>
        </div>
      } @else { <p>Both runs used the same choices.</p> }
      @if (old.run.version !== now()?.run?.version) { <p>The tool changed from version {{ old.run.version }} to version {{ now()?.run?.version }}.</p> }
      </div>
      <div class="panel"><h2>Results</h2>
      @if (!steps().length) { <p>No step has a result in both runs.</p> }
      @else {
        <div class="row">
          <mat-form-field>
            <mat-label>Result</mat-label>
            <mat-select [ngModel]="step()" (ngModelChange)="step.set($event)">@for (s of steps(); track s) { <mat-option [value]="s">{{ s }}</mat-option> }</mat-select>
          </mat-form-field>
          <mat-form-field>
            <mat-label>Match rows by</mat-label>
            <mat-select multiple [ngModel]="keys()" (ngModelChange)="keys.set($event)">@for (c of columns(); track c.name) { <mat-option [value]="c.name">{{ c.name }}</mat-option> }</mat-select>
          </mat-form-field>
          <mat-form-field>
            <mat-label>Compare</mat-label>
            <mat-select multiple [ngModel]="measures()" (ngModelChange)="measures.set($event)">
              @for (c of columns(); track c.name) { @if (numeric(c)) { <mat-option [value]="c.name">{{ c.name }}</mat-option> } }
            </mat-select>
          </mat-form-field>
          <mat-checkbox [ngModel]="unchanged()" (ngModelChange)="unchanged.set($event)">Include rows that are the same</mat-checkbox>
        </div>
        <p class="muted">Rows with the same values in the columns to match by are added up.</p>
        @if (changes.isLoading()) { <mat-progress-bar mode="indeterminate" aria-label="Comparing" /> }
        @if (columns().length && !measures().length) { <p>Choose a number column to compare.</p> }
        @else if (result(); as r) {
          <p role="status">{{ summary() }}</p>
          @if (r.rows.length) {
            <div class="table-scroll">
              <table class="data">
                <thead><tr>@for (c of r.columns; track c.name) { <th scope="col" [class.number]="numeric(c) && $index >= keys().length">{{ c.name }}</th> }</tr></thead>
                <tbody>
                  @for (row of r.rows; track $index) {
                    <tr>
                      @for (value of row; track $index) {
                        @let measure = $index - keys().length;
                        @if (measure < 0) { <td>{{ value === null ? '(blank)' : display(value, r.columns[$index]) }}</td> }
                        @else if (value === null) { <td class="number muted">none</td> }
                        @else { <td class="number" [class.change]="measure % 3 === 2">{{ measure % 3 === 2 && +value > 0 ? '+' : '' }}{{ +value | number: '1.0-4' }}</td> }
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        }
      }</div>
    }
  `,
  styles: `.wide { width: min(100%, 560px); } .row { flex-wrap: wrap; gap: 12px; } .change { font-weight: 600; } p:first-child { margin-top: 0; }`,
})
export class Compare {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  readonly id = input.required<string>();
  /** The run to compare with, from the address. Without it, the last one before this run is used. */
  readonly with = input<string>();
  protected readonly display = display;
  protected readonly numeric = numeric;

  private readonly current = resource({ params: () => this.id(), loader: ({ params }) => this.api.run(params) });
  protected readonly now = computed(() => (this.current.hasValue() ? this.current.value() : undefined));
  protected readonly others = resource({
    params: () => this.now()?.run,
    loader: async ({ params }) => (await this.api.runs(params.toolId)).filter((r) => r.id !== params.id && r.status === 'SUCCEEDED'),
  });
  protected readonly since = computed(() => {
    const others = this.others.hasValue() ? this.others.value() : [];
    const at = this.now()?.run.requestedAt ?? '';
    return this.with() ?? (others.find((r) => r.requestedAt < at) ?? others[0])?.id;
  });
  private readonly earlier = resource({ params: () => this.since(), loader: ({ params }) => this.api.run(params) });
  protected readonly before = computed(() => (this.earlier.hasValue() ? this.earlier.value() : undefined));
  protected readonly choices = computed(() => changedInputs(this.before()?.run.inputs ?? '{}', this.now()?.run.inputs ?? '{}'));

  protected readonly steps = computed(() => {
    const done = new Set(this.before()?.steps.filter((s) => s.status === 'SUCCEEDED').map((s) => s.stepId));
    return (this.now()?.steps ?? []).filter((s) => s.status === 'SUCCEEDED' && done.has(s.stepId) && !this.now()?.documents.includes(s.stepId)).map((s) => s.stepId);
  }, { equal: (a, b) => a.join('\n') === b.join('\n') });
  /** The last step usually holds the answer. */
  protected readonly step = linkedSignal(() => this.steps().at(-1));
  private readonly first = resource({
    params: () => (this.step() ? { run: this.id(), step: this.step() ?? '' } : undefined),
    loader: ({ params }) => this.api.rows(params.run, params.step, FIRST_ROW),
  });
  protected readonly columns = computed(() => (this.first.hasValue() ? this.first.value().columns : []));
  protected readonly keys = linkedSignal(() => this.columns().filter((c) => !numeric(c)).map((c) => c.name).slice(0, 10));
  /** Whole numbers are often codes, so they are used only if there is nothing else. */
  protected readonly measures = linkedSignal(() => {
    const amounts = this.columns().filter((c) => numeric(c) && c.type !== 'LONG');
    return (amounts.length ? amounts : this.columns().filter(numeric)).map((c) => c.name).slice(0, 3);
  });
  protected readonly unchanged = signal(false);
  protected readonly changes = resource({
    params: () => {
      const since = this.before()?.run.id;
      const step = this.step();
      return since && step && this.columns().length && this.measures().length
        ? { run: this.id(), since, step, by: this.keys(), measures: this.measures(), unchanged: this.unchanged() } : undefined;
    },
    loader: ({ params: p }) => this.api.changes(p.run, p.step, p.since, p.by, p.measures, p.unchanged),
  });
  protected readonly result = computed(() => (this.changes.hasValue() ? this.changes.value() : undefined));
  protected readonly summary = computed(() => {
    const { rows, total } = this.result() ?? { rows: [], total: 0 };
    const what = this.unchanged() ? 'row' : 'difference';
    if (!total) {
      return this.unchanged() ? 'Neither result has any rows.' : 'Nothing changed.';
    }
    return rows.length < total ? `${total.toLocaleString()} ${what}s. The ${rows.length} largest changes are shown.` : `${total} ${what}${total === 1 ? '' : 's'}, largest change first.`;
  });
  protected readonly problem = computed(() => {
    const error = [this.current, this.others, this.earlier, this.first, this.changes].map((r) => r.error()).find(Boolean);
    return error ? errorText(error) : '';
  });

  protected crumbs(): Crumb[] {
    const run = this.now()?.run;
    return [{ name: 'Runs', link: '/runs' }, ...(run ? [{ name: run.toolName, link: ['/runs', run.id] }] : [])];
  }

  protected choose(run: string): void {
    void this.router.navigate([], { queryParams: { with: run }, replaceUrl: true });
  }
}
