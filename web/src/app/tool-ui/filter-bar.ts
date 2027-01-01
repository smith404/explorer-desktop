// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ToolState } from './tool-state';

/** Lists what the results on the page are limited to, or says that a run carries on by itself. It floats, so that the page does not move when it appears. */
@Component({
  selector: 'app-filter-bar',
  imports: [MatButton, RouterLink],
  template: `
    @if (state.selections().length) {
      <section aria-label="Filters">
        <span role="status">Showing only @for (s of state.selections(); track $index) { <span class="hidden">{{ s.column }}: {{ describe(s.values) }}.</span> }</span>
        @for (s of state.selections(); track $index) {
          <button type="button" class="chip" [attr.aria-label]="'Stop filtering by ' + s.column" (click)="state.unselect(s)">{{ s.column }}: <strong>{{ describe(s.values) }}</strong> ✕</button>
        }
        <button mat-button type="button" (click)="state.selections.set([])">Show everything</button>
      </section>
    } @else if (state.running()) {
      <section class="going" role="status">You can leave this page. The run carries on, and its results will be under <a routerLink="/runs">Runs</a>.</section>
    }
  `,
  styles: `
    :host { position: sticky; bottom: 12px; z-index: 5; display: block; }
    section {
      display: flex; flex-wrap: wrap; align-items: center; gap: 8px; width: fit-content; margin: 0 auto; padding: 6px 8px 6px 16px; border-radius: 24px;
      background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); box-shadow: var(--mat-sys-level2);
    }
    .going { display: block; padding: 10px 20px; }
    .chip { height: 32px; padding: 0 12px; font: inherit; color: var(--mat-sys-on-secondary-container); background: var(--mat-sys-secondary-container); border: 0; border-radius: 16px; cursor: pointer; }
    .chip:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .hidden { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
  `,
})
export class FilterBar {
  protected readonly state = inject(ToolState);

  protected describe(values: (string | null)[]): string {
    return values.map((v) => v ?? '(blank)').join(', ');
  }
}
