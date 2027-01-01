// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, input, Signal, signal } from '@angular/core';
import { MatPaginator } from '@angular/material/paginator';

/** Shows a long list a page at a time. */
export class Paging<T> {
  private readonly wanted = signal(0);
  readonly size = signal(25);
  readonly total = computed(() => this.items().length);
  /** A filter can leave fewer pages than before. */
  readonly index = computed(() => Math.min(this.wanted(), Math.max(0, Math.ceil(this.total() / this.size()) - 1)));
  readonly page = computed(() => this.items().slice(this.index() * this.size(), (this.index() + 1) * this.size()));

  constructor(private readonly items: Signal<T[]>, readonly sizes: number[] = [25, 50, 100]) {
    this.size.set(sizes[0] ?? this.size());
  }

  turn(event: { pageIndex: number; pageSize: number }): void {
    this.size.set(event.pageSize);
    this.wanted.set(event.pageIndex);
  }
}

/** The controls for {@link Paging}. Hidden when everything fits on one page. */
@Component({
  selector: 'app-pager',
  imports: [MatPaginator],
  template: `
    @let p = paging();
    @if (p.total() > (p.sizes[0] ?? 0)) {
      <mat-paginator [length]="p.total()" [pageIndex]="p.index()" [pageSize]="p.size()" [pageSizeOptions]="p.sizes" showFirstLastButtons (page)="p.turn($event)" [attr.aria-label]="label()" />
    }
  `,
})
export class Pager {
  readonly paging = input.required<Paging<unknown>>();
  readonly label = input('Pages');
}
