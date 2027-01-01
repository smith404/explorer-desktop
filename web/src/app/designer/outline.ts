// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject } from '@angular/core';
import { Widget } from '../core/models';
import { inOrder, isInput, isOutput } from '../tool-ui/layout';
import { DesignState } from './design-state';

interface Row {
  key: string;
  depth: number;
  name: string;
  kind: string;
  /** Null for a tab, which is part of its item. */
  widget: Widget | null;
  parent: string | null;
}

/** For items without words of their own. */
const PLAIN: Partial<Record<Widget['type'], string>> = { RUN: 'Run', RESET: 'Reset', TEXT: 'Line', LIMITS: 'Limits' };

/** Everything on the page as a list, with what is inside sections and tabs below them. */
@Component({
  selector: 'app-outline',
  template: `
    <ul aria-label="What is on the page">
      @for (row of rows(); track row.key) {
        <li [style.padding-left.px]="row.depth * 14">
          @if (row.widget; as w) {
            <button type="button" [class]="side(w)" [attr.aria-current]="w.id === design.selectedId()" (click)="design.reveal(w.id)"><span>{{ row.name }}</span><small>{{ row.kind }}</small></button>
          } @else { <span class="tab">{{ row.name }}</span> }
        </li>
      } @empty { <li class="muted">Nothing yet.</li> }
    </ul>
  `,
  styles: `
    ul { margin: 0; padding: 0; list-style: none; } li { margin-bottom: 2px; }
    button { all: unset; box-sizing: border-box; display: block; width: 100%; padding: 4px 8px; border-left: 3px solid var(--mat-sys-outline-variant); border-radius: 0 4px 4px 0; cursor: pointer; }
    button:hover { background: var(--mat-sys-surface-container-high); } button:focus-visible { outline: 2px solid var(--mat-sys-primary); } button[aria-current='true'] { background: var(--mat-sys-secondary-container); }
    button > * { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; } small, .tab { color: var(--mat-sys-on-surface-variant); } .tab { font: var(--mat-sys-label-medium); padding-left: 8px; }
    .input { border-color: var(--input-side); } .output { border-color: var(--output-side); }
  `,
})
export class Outline {
  protected readonly design = inject(DesignState);
  protected readonly rows = computed(() => this.within(null, 0, 0));

  protected side(w: Widget): string {
    return isInput(w) ? 'input' : isOutput(w) ? 'output' : '';
  }

  private within(parent: string | null, tab: number, depth: number): Row[] {
    return inOrder(this.design.widgets(), parent, tab).flatMap((w): Row[] => {
      const input = this.design.inputs().find((i) => i.name === w.input);
      const row = { key: w.id, depth, name: input?.label || w.input || w.title || w.options.text || PLAIN[w.type] || kindName(w), kind: kindName(w), widget: w, parent };
      if (w.type === 'TABS') {
        return [{ ...row, name: 'Tabs' }, ...(w.options.tabs ?? []).flatMap((name, i): Row[] => [{ key: `${w.id}/${i}`, depth: depth + 1, name: `Tab: ${name}`, kind: '', widget: null, parent: w.id }, ...this.within(w.id, i, depth + 2)])];
      }
      return [row, ...(w.type === 'PANEL' ? this.within(w.id, 0, depth + 1) : [])];
    });
  }
}

/** What an item is called, saying whether people fill it in or get it back. */
export function kindName(w: Pick<Widget, 'type'>): string {
  return {
    INPUT: 'Input', RUN: 'Input: Run button', RESET: 'Input: Reset button', TEXT: 'Text', PANEL: 'Section', TABS: 'Tabs',
    GRID: 'Output: grid', CHART: 'Output: chart', FIGURE: 'Output: figure', DOWNLOAD: 'Output: download', LIMITS: 'Output: limits',
  }[w.type];
}
