// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { CdkTrapFocus } from '@angular/cdk/a11y';
import { CdkConnectedOverlay, CdkOverlayOrigin } from '@angular/cdk/overlay';
import { CdkFixedSizeVirtualScroll, CdkVirtualForOf, CdkVirtualScrollViewport } from '@angular/cdk/scrolling';
import { afterRenderEffect, Component, computed, ElementRef, input, output, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { ListItem } from '../core/models';

type Row = { group: string; item: null } | { group: null; item: ListItem };

/** Picks one or several values from a list that can be long and grouped. */
@Component({
  selector: 'app-choice-picker',
  imports: [CdkConnectedOverlay, CdkFixedSizeVirtualScroll, CdkOverlayOrigin, CdkTrapFocus, CdkVirtualForOf, CdkVirtualScrollViewport, MatButton],
  template: `
    <button type="button" class="field" #field cdkOverlayOrigin #origin="cdkOverlayOrigin" (click)="toggle()" [attr.aria-expanded]="open()"
      aria-haspopup="dialog" [attr.aria-label]="label() + ': ' + summary()">
      <span class="text" [class.muted]="!value().length">{{ summary() }}</span><span aria-hidden="true">▾</span>
    </button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()" [cdkConnectedOverlayHasBackdrop]="true"
      cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop" (backdropClick)="close()" (overlayKeydown)="keydown($event)">
      <div class="popup" role="dialog" aria-modal="true" cdkTrapFocus [attr.aria-label]="label()">
        <input #box type="search" class="search" placeholder="Search" [attr.aria-label]="'Search ' + label()" [value]="search()" (input)="search.set($any($event.target).value)" />
        @if (multiple()) {
          <div class="actions">
            <button mat-button type="button" (click)="selectShown()">Select {{ search() ? 'shown' : 'all' }}</button>
            <button mat-button type="button" (click)="changed.emit([])">Clear</button>
            <span class="muted">{{ value().length }} of {{ items().length }}</span>
          </div>
        }
        <cdk-virtual-scroll-viewport itemSize="32" [style.height.px]="height()">
          <div *cdkVirtualFor="let row of rows(); trackBy: key" class="option">
            @if (row.item; as item) {
              <label>
                <input [type]="multiple() ? 'checkbox' : 'radio'" [checked]="chosen().has(item.value)" (change)="pick(item.value)" (click)="again(item.value)" />
                <span class="text">{{ item.label || item.value }}</span>
                @if (item.label && item.label !== item.value) { <span class="muted">{{ item.value }}</span> }
              </label>
            } @else if (multiple()) {
              <button type="button" class="group" [attr.aria-label]="'Select everything in ' + row.group" (click)="selectGroup(row.group ?? '')">{{ row.group }}</button>
            } @else { <span class="group">{{ row.group }}</span> }
          </div>
        </cdk-virtual-scroll-viewport>
        @if (!rows().length) { <p class="muted none">{{ items().length ? 'Nothing matches' : 'There are no choices' }}</p> }
      </div>
    </ng-template>
  `,
  styleUrl: './picker.scss',
})
export class ChoicePicker {
  readonly items = input.required<ListItem[]>();
  readonly value = input.required<string[]>();
  readonly multiple = input(false);
  readonly label = input('');
  readonly changed = output<string[]>();
  protected readonly open = signal(false);
  private readonly box = viewChild<ElementRef<HTMLElement>>('box');
  private readonly field = viewChild.required<ElementRef<HTMLElement>>('field');
  protected readonly search = signal('');

  protected readonly chosen = computed(() => new Set(this.value()));
  private readonly shown = computed(() => {
    const text = this.search().trim().toLowerCase();
    return text ? this.items().filter((i) => `${i.label ?? ''} ${i.value} ${i.group ?? ''}`.toLowerCase().includes(text)) : this.items();
  });
  protected readonly rows = computed<Row[]>(() => {
    const groups = Map.groupBy(this.shown(), (i) => i.group ?? '');
    return [...groups].flatMap(([group, items]) => [
      ...(group ? [{ group, item: null }] : []), ...items.map((item) => ({ group: null, item })),
    ]);
  });
  protected readonly height = computed(() => Math.min(320, this.rows().length * 32));
  protected readonly summary = computed(() => {
    const labels = this.items().filter((i) => this.chosen().has(i.value)).map((i) => i.label || i.value);
    if (!labels.length) {
      return this.multiple() ? 'None selected' : 'Choose…';
    }
    return labels.length <= 3 ? labels.join(', ') : labels.length === this.items().length ? `All ${labels.length}` : `${labels.length} selected`;
  });
  protected readonly key = (_: number, row: Row) => row.item?.value ?? `group ${row.group}`;

  constructor() {
    afterRenderEffect(() => this.box()?.nativeElement.focus());
  }

  protected toggle(): void {
    this.search.set('');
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

  protected pick(value: string): void {
    if (!this.multiple()) {
      this.changed.emit([value]);
      this.close();
      return;
    }
    this.emit(this.chosen().has(value) ? this.value().filter((v) => v !== value) : [...this.value(), value]);
  }

  /** Choosing the current value again just closes the list. */
  protected again(value: string): void {
    if (!this.multiple() && this.chosen().has(value)) {
      this.close();
    }
  }

  protected selectShown(): void {
    this.emit([...this.value(), ...this.shown().map((i) => i.value)]);
  }

  /** Selects a whole group, or clears it if it is all selected. */
  protected selectGroup(group: string): void {
    const values = this.shown().filter((i) => i.group === group).map((i) => i.value);
    this.emit(values.every((v) => this.chosen().has(v)) ? this.value().filter((v) => !values.includes(v)) : [...this.value(), ...values]);
  }

  /** Keeps the list's own order, so tables and charts do not depend on the order of clicking. */
  private emit(values: string[]): void {
    const wanted = new Set(values);
    this.changed.emit(this.items().filter((i) => wanted.has(i.value)).map((i) => i.value));
  }
}
