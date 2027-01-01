// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input } from '@angular/core';
import { Widget } from '../core/models';
import { GAP, inOrder, isInput, isOutput } from '../tool-ui/layout';
import { WidgetView } from '../tool-ui/widget-view';
import { DesignState } from './design-state';
import { cellSize, DragState } from './drag';
import { Reviewer } from './reviewer';

const ARROWS: Record<string, [number, number]> = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };

/** The page being designed. Items can be moved and resized with a pointer or the arrow keys. */
@Component({
  selector: 'app-canvas',
  imports: [WidgetView],
  template: `
    @for (w of shown(); track w.id) {
      <div class="item" role="group" tabindex="0" [class.fixed]="design.locked()" [class.selected]="w.id === design.selectedId()" [class.input]="isInput(w)" [class.output]="isOutput(w)" [attr.data-widget]="w.id"
        [attr.aria-label]="describe(w)" [attr.aria-current]="w.id === design.selectedId()"
        [style.grid-column]="w.x + 1 + ' / span ' + w.w" [style.grid-row]="w.y + 1 + ' / span ' + w.h"
        (pointerdown)="grab($event, w)" (focus)="design.selectedId.set(w.id)" (keydown)="key($event, w)">
        @switch (w.type) {
          @case ('PANEL') { <div class="bar">{{ w.options.folds ? '▾ ' : '' }}{{ w.title || 'Section' }}</div><app-canvas class="space" [attr.data-space]="w.id" data-tab="0" [parent]="w.id" /> }
          @case ('TABS') {
            <div class="bar">
              @for (name of w.options.tabs ?? []; track $index) {
                <button type="button" [class.current]="$index === tabOf(w)" (pointerdown)="$event.stopPropagation()" (click)="showTab(w, $index)">{{ name }}</button>
              }
            </div>
            <app-canvas class="space" [attr.data-space]="w.id" [attr.data-tab]="tabOf(w)" [parent]="w.id" [tab]="tabOf(w)" />
          }
          @default { <div class="preview" inert><app-widget [widget]="w" /></div> }
        }
        @if (about(w); as a) { <span class="about" [class.alone]="a.alone" [title]="a.title">{{ a.text }}</span> }
        @if (!design.locked()) { <span class="handle" aria-hidden="true" (pointerdown)="resize($event, w)"></span> }
      </div>
    }
    @if (target(); as t) { <div class="target" [style.grid-column]="t.x + 1 + ' / span ' + t.w" [style.grid-row]="t.y + 1 + ' / span ' + t.h"></div> }
  `,
  styles: `
    :host { display: grid; grid-template-columns: repeat(12, minmax(0, 1fr)); grid-auto-rows: 40px; gap: 8px; min-height: 88px; position: relative; }
    .item { position: relative; min-width: 0; min-height: 0; box-sizing: border-box; padding: 4px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; background: var(--mat-sys-surface-container-lowest); cursor: grab; touch-action: none; user-select: none; }
    .fixed { cursor: default; touch-action: auto; }
    .item:focus-visible, .selected { outline: 2px solid var(--mat-sys-primary); }
    .item.input { border-left: 4px solid var(--input-side); } .item.output { border-left: 4px solid var(--output-side); }
    .preview { height: 100%; overflow: hidden; pointer-events: none; }
    .bar { height: 32px; display: flex; gap: 4px; align-items: center; font: var(--mat-sys-title-small); }
    .bar button { all: unset; padding: 4px 12px; cursor: pointer; border-bottom: 2px solid transparent; }
    .bar .current { border-color: var(--mat-sys-primary); }
    .space { min-height: calc(100% - 32px); }
    .handle { position: absolute; right: 0; bottom: 0; width: 16px; height: 16px; cursor: nwse-resize; touch-action: none; background: linear-gradient(135deg, transparent 50%, var(--mat-sys-outline) 50%); border-bottom-right-radius: 6px; }
    .about { position: absolute; top: -9px; right: 8px; max-width: calc(100% - 24px); box-sizing: border-box; padding: 0 6px; z-index: 1; border-radius: 8px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font: 11px/15px Consolas, monospace; color: var(--mat-sys-on-surface-variant); background: var(--mat-sys-surface-container-high); }
    .alone { color: light-dark(#7a4a00, #fdd663); background: color-mix(in srgb, #f9ab00 25%, var(--mat-sys-surface-container-lowest)); }
    .target { background: var(--mat-sys-primary); opacity: 0.25; border-radius: 6px; pointer-events: none; z-index: 2; }
  `,
})
export class Canvas {
  protected readonly design = inject(DesignState);
  private readonly drag = inject(DragState);
  private readonly reviewer = inject(Reviewer);
  readonly parent = input<string | null>(null);
  readonly tab = input(0);
  protected readonly shown = computed(() => inOrder(this.design.widgets(), this.parent(), this.tab()));
  protected readonly target = computed(() => {
    const drop = this.drag.drop();
    return drop?.parent === this.parent() && drop.tab === this.tab() ? drop : null;
  });

  protected readonly isInput = isInput;
  protected readonly isOutput = isOutput;

  protected describe(w: Widget): string {
    return `${w.title || w.input || w.options.text || w.type.toLowerCase()}, column ${w.x + 1}, row ${w.y + 1}.${this.design.locked() ? '' : ' Arrow keys move, Shift and arrow keys resize.'}`;
  }

  /** Where the data of a field goes, or where that of a result comes from. */
  protected about(w: Widget): { text: string; title: string; alone: boolean } | null {
    if (w.type === 'INPUT' && w.input) {
      const { input } = w;
      const steps = [...new Set(this.reviewer.uses(input).map((u) => u.step))];
      const helps = this.design.inputs().some((i) => i.parent === input);
      const alone = !!this.reviewer.review() && !steps.length && !helps;
      return { text: `${input} ${steps.length ? `→ ${steps.join(', ')}` : alone ? '→ not used' : ''}`, title: alone ? `No step uses ${input} yet` : `The name in the data is ${input}`, alone };
    }
    return w.step ? { text: `← ${w.step}`, title: `Shows what ${w.step} returns`, alone: false } : null;
  }

  protected tabOf(w: Widget): number {
    return Math.min(this.design.tabs()[w.id] ?? 0, Math.max(0, (w.options.tabs?.length ?? 1) - 1));
  }

  protected showTab(w: Widget, index: number): void {
    this.design.selectedId.set(w.id);
    this.design.tabs.update((t) => ({ ...t, [w.id]: index }));
  }

  protected grab(event: PointerEvent, w: Widget): void {
    event.stopPropagation();
    this.design.selectedId.set(w.id);
    if (event.button !== 0 || this.design.locked()) {
      return;
    }
    const area = (event.currentTarget as HTMLElement).getBoundingClientRect();
    this.drag.track(event, w, { x: event.clientX - area.left, y: event.clientY - area.top },
      (drop) => this.design.place(w.id, drop, { parent: drop.parent, tab: drop.tab }), w.id);
  }

  protected resize(event: PointerEvent, w: Widget): void {
    event.stopPropagation();
    this.design.selectedId.set(w.id);
    const item = (event.currentTarget as HTMLElement).parentElement;
    const space = item?.parentElement;
    if (!item || !space) {
      return;
    }
    const cell = cellSize(space);
    const area = item.getBoundingClientRect();
    let size = { w: w.w, h: w.h };
    this.drag.follow(event, (e) => {
      size = {
        w: Math.min(12 - w.x, Math.max(1, Math.round((e.clientX - area.left + GAP) / cell.width))),
        h: Math.max(1, Math.round((e.clientY - area.top + GAP) / cell.height)),
      };
      this.drag.drop.set({ parent: w.parent, tab: w.tab, x: w.x, y: w.y, ...size });
    }, () => {
      if (this.drag.drop()) {
        this.drag.drop.set(null);
        this.design.place(w.id, { ...w, ...size });
      }
    });
  }

  protected key(event: KeyboardEvent, w: Widget): void {
    if (event.target !== event.currentTarget || this.design.locked()) {
      return;
    }
    const arrow = ARROWS[event.key];
    if (arrow) {
      const [dx, dy] = arrow;
      this.design.place(w.id, event.shiftKey ? { ...w, w: w.w + dx, h: w.h + dy } : { ...w, x: w.x + dx, y: w.y + dy }, undefined, `keys ${w.id}`);
    } else if (event.key === 'Delete' || event.key === 'Backspace') {
      this.design.remove(w.id);
    } else {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
  }
}
