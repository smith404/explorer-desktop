// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { CdkTrapFocus } from '@angular/cdk/a11y';
import { CdkConnectedOverlay, CdkOverlayOrigin } from '@angular/cdk/overlay';
import { afterRenderEffect, Component, computed, ElementRef, input, output, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatButtonToggle, MatButtonToggleGroup } from '@angular/material/button-toggle';
import { provideNativeDateAdapter } from '@angular/material/core';
import { MatCalendar, MatCalendarCellCssClasses } from '@angular/material/datepicker';
import { byText } from '../core/text';

const DAY_MS = 86_400_000;
const MAX_RANGE_DAYS = 5000;

export function toText(date: Date): string {
  return [date.getFullYear(), date.getMonth() + 1, date.getDate()].map((n) => String(n).padStart(2, '0')).join('-');
}

function toDate(text: string): Date {
  const [year = 0, month = 1, day = 1] = text.split('-').map(Number);
  return new Date(year, month - 1, day);
}

/** Picks one date, several dates or a range. When given a list, only its dates can be picked. */
@Component({
  selector: 'app-date-picker',
  imports: [CdkConnectedOverlay, CdkOverlayOrigin, CdkTrapFocus, MatButton, MatButtonToggle, MatButtonToggleGroup, MatCalendar],
  providers: [provideNativeDateAdapter()],
  template: `
    <button type="button" class="field" #field cdkOverlayOrigin #origin="cdkOverlayOrigin" (click)="toggle()" [attr.aria-expanded]="open()"
      aria-haspopup="dialog" [attr.aria-label]="label() + ': ' + summary()">
      <span class="text" [class.muted]="!value().length">{{ summary() }}</span><span aria-hidden="true">▾</span>
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()" [cdkConnectedOverlayHasBackdrop]="true"
      cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop" (backdropClick)="close()" (overlayKeydown)="keydown($event)">
      <div class="popup" role="dialog" aria-modal="true" cdkTrapFocus [attr.aria-label]="label()">
        @if (multiple()) {
          <div class="actions">
            <mat-button-toggle-group [value]="range()" (change)="setRange($event.value)" aria-label="How to pick dates" hideSingleSelectionIndicator>
              <mat-button-toggle [value]="false">Dates</mat-button-toggle>
              <mat-button-toggle [value]="true">Range</mat-button-toggle>
            </mat-button-toggle-group>
            <button mat-button type="button" (click)="changed.emit([])">Clear</button>
            <span class="muted">{{ start() ? 'Now pick the end' : value().length + ' picked' }}</span>
          </div>
        }
        <mat-calendar [startAt]="startAt()" [selected]="multiple() ? null : startAt()" [dateFilter]="allowed" [dateClass]="marks()"
          [minDate]="bounds().min" [maxDate]="bounds().max" (selectedChange)="pick($event)" (_userSelection)="done()" />
      </div>
    </ng-template>
  `,
  styleUrl: './picker.scss',
})
export class DatePicker {
  /** Dates that can be picked, as YYYY-MM-DD, or null for any date. */
  readonly dates = input<string[] | null>(null);
  readonly value = input.required<string[]>();
  readonly multiple = input(false);
  readonly label = input('');
  readonly changed = output<string[]>();
  protected readonly open = signal(false);
  private readonly field = viewChild.required<ElementRef<HTMLElement>>('field');
  protected readonly range = signal(false);
  protected readonly start = signal<string | null>(null);
  private readonly calendar = viewChild(MatCalendar);

  constructor() {
    // The arrow keys move from the chosen day, as soon as the calendar opens.
    afterRenderEffect(() => this.calendar()?.focusActiveCell());
  }

  private readonly valid = computed(() => (this.dates() ? new Set(this.dates()) : null));
  protected readonly allowed = (date: Date | null) => !!date && (this.valid()?.has(toText(date)) ?? true);
  protected readonly bounds = computed(() => {
    const sorted = [...(this.dates() ?? [])].sort(byText);
    const [first, last] = [sorted[0], sorted.at(-1)];
    return { min: first ? toDate(first) : null, max: last ? toDate(last) : null };
  });
  protected readonly startAt = computed(() => {
    const latest = [...this.value()].sort(byText).at(-1);
    return latest ? toDate(latest) : this.bounds().max;
  });
  protected readonly marks = computed(() => {
    const picked = new Set([...this.value(), this.start()]);
    return (date: Date): MatCalendarCellCssClasses => (this.multiple() && picked.has(toText(date)) ? 'picked-date' : '');
  });
  protected readonly summary = computed(() => {
    const dates = [...this.value()].sort(byText);
    return !dates.length ? 'Choose…' : dates.length <= 2 ? dates.join(', ') : `${dates.length} dates, ${dates[0]} to ${dates.at(-1)}`;
  });

  protected toggle(): void {
    this.start.set(null);
    this.open.update((o) => !o);
  }

  /** The keyboard goes on from the field, and not from the top of the page. */
  protected close(): void {
    this.field().nativeElement.focus();
    this.open.set(false);
  }

  protected keydown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      this.close();
    }
  }

  /** One date is all there is to choose. The calendar reports no change when it is the one that was chosen before. */
  protected done(): void {
    if (!this.multiple()) {
      this.close();
    }
  }

  protected setRange(range: boolean): void {
    this.range.set(range);
    this.start.set(null);
  }

  protected pick(date: Date | null): void {
    if (!date) {
      return;
    }
    const text = toText(date);
    if (!this.multiple()) {
      this.changed.emit([text]);
    } else if (!this.range()) {
      this.changed.emit(this.value().includes(text) ? this.value().filter((d) => d !== text) : [...this.value(), text].sort(byText));
    } else if (this.start()) {
      const [from = '', to = ''] = [this.start() ?? '', text].sort(byText);
      this.changed.emit(this.between(from, to));
      this.start.set(null);
    } else {
      this.start.set(text);
    }
    // The calendar only looks at the marks again when told that something changed.
    setTimeout(() => this.calendar()?.updateTodaysDate());
  }

  private between(from: string, to: string): string[] {
    const dates = this.dates();
    if (dates) {
      return dates.filter((d) => d >= from && d <= to).sort(byText);
    }
    const first = toDate(from);
    // Adding half a day before rounding allows for days that are an hour short or long.
    const days = Math.floor((toDate(to).getTime() - first.getTime() + DAY_MS / 2) / DAY_MS);
    return Array.from({ length: Math.min(days + 1, MAX_RANGE_DAYS) }, (_, i) =>
      toText(new Date(first.getFullYear(), first.getMonth(), first.getDate() + i)));
  }
}
