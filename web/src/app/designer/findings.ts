// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, output } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Finding, Level } from './advice';
import { DesignState } from './design-state';
import { Reviewer } from './reviewer';

const LEVELS: Record<Level, { sign: string; name: string }> = {
  ERROR: { sign: '✕', name: 'Will not work' }, WARNING: { sign: '!', name: 'Probably not what you want' }, HINT: { sign: 'i', name: 'Easier for users' },
};

/** What could be better about a tool, with a way to go to it and to put it right. */
@Component({
  selector: 'app-findings',
  imports: [MatButton],
  template: `
    <ul>
      @for (f of findings(); track f.level + f.text) {
        <li [class]="f.level.toLowerCase()">
          <span class="sign" role="img" [attr.aria-label]="levels[f.level].name" [title]="levels[f.level].name">{{ levels[f.level].sign }}</span>
          <span class="text">{{ f.text }}</span>
          <span class="do">
            @if (!here() && (f.widget || f.step)) { <button mat-button type="button" (click)="go(f)">Show me</button> }
            @if (f.connect && !design.locked()) { <button mat-button type="button" (click)="go(f); connecting.emit()">Connect it</button> }
            @if (!design.locked() && f.fix; as fix) { <button mat-stroked-button type="button" (click)="fix.apply(design)">{{ fix.label }}</button> }
          </span>
        </li>
      }
    </ul>
  `,
  styles: `
    ul { margin: 0; padding: 0; list-style: none; display: flex; flex-direction: column; gap: 6px; }
    li { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; padding: 6px 10px; border-radius: 6px; background: var(--mat-sys-surface-container-low); border-left: 3px solid var(--edge); }
    .error { --edge: var(--mat-sys-error); color: inherit; } .warning { --edge: light-dark(#b26a00, #f9ab00); } .hint { --edge: var(--mat-sys-primary); }
    .sign { flex: none; width: 18px; height: 18px; border-radius: 50%; text-align: center; font: 700 11px/18px sans-serif; color: var(--mat-sys-surface-container-lowest); background: var(--edge); }
    .text { flex: 1 1 200px; } .do { display: flex; flex-wrap: wrap; gap: 4px; margin-left: auto; }
  `,
})
export class Findings {
  protected readonly design = inject(DesignState);
  private readonly reviewer = inject(Reviewer);
  readonly findings = input.required<Finding[]>();
  /** True beside the item that these are about. */
  readonly here = input(false);
  /** A choice is to be put into a query. */
  readonly connecting = output();
  protected readonly levels = LEVELS;

  protected go(f: Finding): void {
    if (f.widget) {
      this.design.reveal(f.widget);
    }
    if (f.step) {
      this.reviewer.show({ step: f.step, ...(f.line ? { line: f.line } : {}) });
    }
  }
}
