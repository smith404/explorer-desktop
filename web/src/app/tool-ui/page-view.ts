// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatTab, MatTabGroup } from '@angular/material/tabs';
import { Widget } from '../core/models';
import { fold, inOrder, isOutput } from './layout';
import { ToolState } from './tool-state';
import { WidgetView } from './widget-view';

/** Lays out the widgets of a page, or of one panel or tab within it. */
@Component({
  selector: 'app-page-view',
  imports: [MatTab, MatTabGroup, WidgetView],
  template: `
    @for (w of shown(); track w.id) {
      <section class="cell" [attr.data-tour-id]="'widget-' + w.id" [class.card]="cards.has(w.type)" [class.folded]="folded().has(w.id)"
        [style.grid-column]="w.x + 1 + ' / span ' + w.w" [style.grid-row]="w.y + 1 + ' / span ' + w.h" [style.--rows]="w.h">
        @switch (w.type) {
          @case ('PANEL') {
            @if (w.options.folds) { <h2><button type="button" class="fold" [attr.aria-expanded]="!folded().has(w.id)" (click)="toggle(w)"><span aria-hidden="true">{{ folded().has(w.id) ? '▸' : '▾' }}</span> {{ w.title }}</button></h2> } @else { <h2>{{ w.title }}</h2> }
            <app-page-view [hidden]="folded().has(w.id)" [widgets]="widgets()" [parent]="w.id" /> }
          @case ('TABS') {
            <mat-tab-group [selectedIndex]="tabs()[w.id] ?? 0" (selectedIndexChange)="select(w.id, $event)" animationDuration="0" mat-stretch-tabs="false">
              @for (name of w.options.tabs ?? []; track $index) {
                <mat-tab [label]="name" />
              }
            </mat-tab-group>
            @for (index of [tabs()[w.id] ?? 0]; track index) { <app-page-view [widgets]="widgets()" [parent]="w.id" [tab]="index" /> }
          }
          @default { <app-widget [widget]="w" /> }
        }
      </section>
    }
  `,
  styleUrl: './page.scss',
})
export class PageView {
  private readonly state = inject(ToolState, { optional: true });
  readonly widgets = input.required<Widget[]>();
  protected readonly cards = new Set<Widget['type']>(['PANEL', 'GRID', 'CHART', 'FIGURE', 'LIMITS']);
  readonly parent = input<string | null>(null);
  readonly tab = input(0);
  protected readonly shown = computed(() => fold(inOrder(this.widgets(), this.parent(), this.tab()), this.folded()));
  protected readonly tabs = signal<Record<string, number>>({});
  /** What people did to sections that fold. */
  private readonly toggled = signal<Record<string, boolean>>({});
  protected readonly folded = computed(() => new Set(this.widgets().filter((w) => w.type === 'PANEL' && w.options.folds && (this.toggled()[w.id] ?? !!w.options.closed)).map((w) => w.id)));

  constructor() {
    // After a run starts, tabs that only have input make way for the first one with output.
    effect(() => {
      if (this.state?.run()?.run.id) {
        untracked(() => this.showOutput());
      }
    });
  }

  private showOutput(): void {
    for (const w of this.shown().filter((t) => t.type === 'TABS')) {
      const output = (w.options.tabs ?? []).map((_, tab) => this.widgets().some((c) => c.parent === w.id && c.tab === tab && this.hasOutput(c)));
      if (output.includes(true) && !output[this.tabs()[w.id] ?? 0]) {
        this.select(w.id, output.indexOf(true));
      }
    }
  }

  private hasOutput(w: Widget): boolean {
    return isOutput(w) || this.widgets().some((c) => c.parent === w.id && this.hasOutput(c));
  }

  protected toggle(w: Widget): void {
    this.toggled.update((t) => ({ ...t, [w.id]: !this.folded().has(w.id) }));
  }

  protected select(id: string, index: number): void {
    this.tabs.update((t) => ({ ...t, [id]: index }));
  }
}
