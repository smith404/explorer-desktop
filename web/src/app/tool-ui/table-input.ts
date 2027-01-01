// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { MatButtonToggle, MatButtonToggleGroup } from '@angular/material/button-toggle';
import { InputSpec, TableColumn, TableRow } from '../core/models';

type Cell = string | number | boolean | null;

/** A row for each chosen value, such as the notches to apply to each country. One setting can also cover every row. */
@Component({
  selector: 'app-table-input',
  imports: [MatButtonToggle, MatButtonToggleGroup],
  template: `
    <mat-button-toggle-group [value]="shared()" (change)="share($event.value)" [attr.aria-label]="'How to set ' + label()" hideSingleSelectionIndicator>
      <mat-button-toggle [value]="false">One each</mat-button-toggle>
      <mat-button-toggle [value]="true">Same for all</mat-button-toggle>
    </mat-button-toggle-group>
    @if (!rows().length) { <p class="muted">Rows appear here when you choose values in {{ parentLabel() }}.</p> }
    @else {
      <div class="rows">
        <table class="data">
          <thead><tr><th scope="col">{{ parentLabel() }}</th>
            @for (column of spec().columns; track column.name) { <th scope="col">{{ column.label || column.name }}</th> }</tr></thead>
          <tbody>
            @for (row of shared() ? rows().slice(0, 1) : rows(); track shared() ? 'all' : row.key) {
              <tr>
                <th scope="row">{{ shared() ? 'All ' + rows().length + ' selected' : labels()(row.key) }}</th>
                @for (column of spec().columns; track column.name) {
                  <td>
                    @switch (column.type) {
                      @case ('INTEGER') {
                        <span class="stepper" [class.down]="number(row, column) < 0" [class.up]="number(row, column) > 0">
                          <button type="button" [attr.aria-label]="'Lower ' + name(row, column)" [disabled]="atLimit(row, column, -1)" (click)="step(row, column, -1)">−</button>
                          <output>{{ signed(number(row, column)) }}</output>
                          <button type="button" [attr.aria-label]="'Raise ' + name(row, column)" [disabled]="atLimit(row, column, 1)" (click)="step(row, column, 1)">+</button>
                        </span>
                      }
                      @case ('BOOLEAN') {
                        <input type="checkbox" [attr.aria-label]="name(row, column)" [checked]="row[column.name] === 'true' || row[column.name] === true"
                          (change)="change(row, column, $any($event.target).checked)" />
                      }
                      @default {
                        <input [type]="column.type === 'DECIMAL' ? 'number' : column.type === 'DATE' ? 'date' : 'text'" step="any" [attr.aria-label]="name(row, column)"
                          [min]="column.min" [max]="column.max" [value]="row[column.name] ?? ''" (change)="change(row, column, $any($event.target).value)" />
                      }
                    }
                  </td>
                }
              </tr>
            }
          </tbody>
        </table>
      </div>
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 8px; height: 100%; align-items: flex-start; }
    .rows { overflow: auto; min-height: 0; width: 100%; }
    thead th { position: sticky; top: 0; background: var(--mat-sys-surface-container-lowest); z-index: 1; }
    .stepper { display: inline-flex; align-items: center; border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
    .stepper button { all: unset; width: 28px; height: 28px; text-align: center; cursor: pointer; }
    .stepper button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .stepper button:disabled { opacity: 0.35; cursor: default; }
    output { min-width: 32px; text-align: center; font-variant-numeric: tabular-nums; }
    .down output { color: var(--mat-sys-error); font-weight: 600; }
    .up output { font-weight: 600; }
    input:not([type='checkbox']) { width: 110px; height: 28px; box-sizing: border-box; font: inherit; color: inherit; background: transparent; border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
  `,
})
export class TableInput {
  readonly spec = input.required<InputSpec>();
  readonly rows = input.required<TableRow[]>();
  readonly label = input('');
  readonly parentLabel = input('');
  readonly labels = input<(key: string) => string>((key) => key);
  readonly changed = output<TableRow[]>();
  protected readonly shared = signal(false);
  private readonly first = computed(() => this.rows()[0]);
  /** What every row is set to while one setting covers them all. */
  private sharedCells: Record<string, Cell> = {};
  /** What each row held before one setting covered them all. Forgotten once that setting is changed, because then it is meant. */
  private own?: Map<string, TableRow>;

  constructor() {
    // Values chosen later get the shared setting too.
    effect(() => {
      const rows = this.rows();
      if (this.shared() && rows.some((r) => this.spec().columns.some((c) => r[c.name] !== this.sharedCells[c.name]))) {
        untracked(() => this.applyShared());
      }
    });
  }

  protected number(row: TableRow, column: TableColumn): number {
    return Number(row[column.name] ?? 0) || 0;
  }

  protected signed(value: number): string {
    return value > 0 ? `+${value}` : value < 0 ? `−${-value}` : '0';
  }

  protected name(row: TableRow, column: TableColumn): string {
    return `${column.label || column.name} for ${this.shared() ? 'all' : this.labels()(row.key)}`;
  }

  protected atLimit(row: TableRow, column: TableColumn, by: number): boolean {
    const next = this.number(row, column) + by;
    return (column.min !== null && next < column.min) || (column.max !== null && next > column.max);
  }

  protected step(row: TableRow, column: TableColumn, by: number): void {
    this.change(row, column, this.number(row, column) + by);
  }

  protected change(row: TableRow, column: TableColumn, value: Cell): void {
    if (this.shared()) {
      this.own = undefined;
      this.sharedCells = { ...this.sharedCells, [column.name]: value };
      this.applyShared();
    } else {
      this.changed.emit(this.rows().map((r) => (r.key === row.key ? { ...r, [column.name]: value } : r)));
    }
  }

  protected share(shared: boolean): void {
    if (shared === this.shared()) {
      return;
    }
    if (!shared) {
      this.shared.set(false);
      if (this.own) {
        this.changed.emit(this.rows().map((r) => this.own?.get(r.key) ?? r));
      }
      return;
    }
    this.own = new Map(this.rows().map((r) => [r.key, r]));
    this.sharedCells = Object.fromEntries(this.spec().columns.map((c) => [c.name, this.first()?.[c.name] ?? c.defaultValue]));
    this.shared.set(true);
  }

  private applyShared(): void {
    this.changed.emit(this.rows().map((r) => ({ ...r, ...this.sharedCells, key: r.key })));
  }
}
