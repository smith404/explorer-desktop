// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, linkedSignal, output, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatPaginator, PageEvent } from '@angular/material/paginator';
import { MatProgressBar } from '@angular/material/progress-bar';
import { Api, errorText } from '../core/api';
import { Column, Filter, Pick, ResultPage, ResultQuery } from '../core/models';
import { display, numeric } from './cells';
import { download, fileName } from './download';

/** Shows a stored result a page at a time. The server does the sorting and searching. */
@Component({
  selector: 'app-result-grid',
  imports: [FormsModule, MatButton, MatFormField, MatInput, MatLabel, MatPaginator, MatProgressBar],
  template: `
    <div class="row">
      <mat-form-field subscriptSizing="dynamic">
        <mat-label>Search this result</mat-label>
        <input matInput [ngModel]="query().search" [ngModelOptions]="{ updateOn: 'change' }" (ngModelChange)="search($event)" />
      </mat-form-field>
      <span class="spacer"></span>
      @if (shown()?.total) {
        <span class="row" data-tour-id="result-export">
          <button mat-button type="button" [disabled]="saving()" (click)="save('XLSX')">Save as Excel</button>
          <button mat-button type="button" [disabled]="saving()" (click)="save('CSV')">Save as CSV</button>
        </span>
      }
    </div>
    @if (problem()) { <p class="error" role="alert">{{ problem() }}</p> }
    @if (page.isLoading() || saving()) { <mat-progress-bar mode="indeterminate" /> }
    @if (page.error(); as error) {
      <p class="error" role="alert">{{ describe(error) }}</p>
    } @else if (shown(); as result) {
      @if (result.ignored?.length) { <p class="muted">Not filtered by {{ result.ignored?.join(', ') }}</p> }
      <div class="table-scroll" data-tour-id="result-grid">
        <table class="data">
          <thead>
            <tr>
              @for (column of result.columns; track column.name) {
                <th scope="col" [class.number]="numeric(column)" [attr.aria-sort]="sortState(column)">
                  <button type="button" (click)="sort(column)">{{ column.name }}{{ arrow(column) }}</button>
                </th>
              }
            </tr>
          </thead>
          <tbody>
            @for (row of result.rows; track $index) {
              <tr>
                @for (value of row; track $index) {
                  <td [class.number]="numeric(result.columns[$index])">
                    @if (clickColumn() === result.columns[$index]?.name) {
                      <button type="button" class="pick" [attr.aria-pressed]="isSelected(value)" (click)="choose($event, value)">{{ value === null ? '(blank)' : display(value, result.columns[$index]) }}</button>
                    } @else { {{ display(value, result.columns[$index]) }} }
                  </td>
                }
              </tr>
            } @empty {
              <tr><td class="muted" [attr.colspan]="result.columns.length">No rows</td></tr>
            }
          </tbody>
        </table>
      </div>
      <mat-paginator [length]="result.total" [pageIndex]="query().offset / query().limit" [pageSize]="query().limit"
        [pageSizeOptions]="[50, 100, 500]" (page)="turn($event)" aria-label="Result pages" />
    }
  `,
  styles: `
    .row { flex-wrap: wrap; }
    th button { all: unset; cursor: pointer; }
    .pick { all: unset; cursor: pointer; color: var(--mat-sys-primary); text-decoration: underline; }
    .pick[aria-pressed='true'] { font-weight: 600; text-decoration-thickness: 2px; }
    .pick:focus-visible, th button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
  `,
})
export class ResultGrid {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  readonly filters = input<Filter[]>([]);
  /** Makes the values of this column clickable. */
  readonly clickColumn = input<string | undefined>(undefined);
  readonly selected = input<Filter[]>([]);
  readonly pick = output<Pick>();

  /** A change of filter returns to the first page. */
  protected readonly query = linkedSignal<Filter[], ResultQuery>({
    source: this.filters, computation: (filters, before) => ({ limit: 50, sort: null, descending: false, search: '', ...before?.value, offset: 0, filters }),
  });
  protected readonly page = resource({
    params: () => ({ run: this.runId(), step: this.stepId(), query: this.query() }),
    loader: ({ params }) => this.api.rows(params.run, params.step, params.query),
  });
  /** The last page stays while the next one loads, so that whoever sorts with the keyboard keeps their place. */
  protected readonly shown = linkedSignal<{ result: string; page?: ResultPage }, ResultPage | undefined>({
    source: () => ({ result: `${this.runId()} ${this.stepId()}`, page: this.page.hasValue() ? this.page.value() : undefined }),
    computation: (now, before) => now.page ?? (before?.source.result === now.result ? before.value : undefined),
  });
  protected readonly describe = errorText;
  protected readonly saving = signal(false);
  protected readonly problem = signal('');

  protected isSelected(value: string | number | boolean | null): boolean {
    return this.selected().some((s) => s.values.includes(value === null ? null : String(value)));
  }

  protected choose(event: MouseEvent, value: string | number | boolean | null): void {
    this.pick.emit({ picked: [{ column: this.clickColumn() ?? '', value: value === null ? null : String(value) }], add: event.ctrlKey || event.metaKey || event.shiftKey });
  }

  protected readonly numeric = numeric;
  protected readonly display = display;

  protected sortState(column: Column): 'ascending' | 'descending' | 'none' {
    const { sort, descending } = this.query();
    if (sort !== column.name) {
      return 'none';
    }
    return descending ? 'descending' : 'ascending';
  }

  protected arrow(column: Column): string {
    return { ascending: ' ▲', descending: ' ▼', none: '' }[this.sortState(column)];
  }

  /** Cycles through ascending, descending and stored order. */
  protected sort(column: Column): void {
    const state = this.sortState(column);
    this.query.update((q) => ({
      ...q, offset: 0, sort: state === 'descending' ? null : column.name, descending: state === 'ascending',
    }));
  }

  /** Saves every row that matches, and not only this page. */
  protected async save(format: 'XLSX' | 'CSV'): Promise<void> {
    this.saving.set(true);
    this.problem.set('');
    try {
      const file = await this.api.exportResult(this.runId(), this.stepId(), format, this.query());
      download(fileName(`${this.stepId()} ${this.runId().slice(0, 8)}`, `.${format.toLowerCase()}`), file);
    } catch (e) {
      this.problem.set(errorText(e));
    } finally {
      this.saving.set(false);
    }
  }

  protected search(text: string): void {
    this.query.update((q) => ({ ...q, offset: 0, search: text.trim() }));
  }

  protected turn(event: PageEvent): void {
    this.query.update((q) => ({ ...q, offset: event.pageIndex * event.pageSize, limit: event.pageSize }));
  }
}
