// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, input } from '@angular/core';
import { LimitResult } from '../core/models';
import { formatNumber } from './cells';
import { Status } from './status';

/** How a run did against each limit of its tool, with the values that matter most. The worst come first, so those past the limit lead the list. */
@Component({
  selector: 'app-limit-results',
  imports: [Status],
  template: `
    @for (r of limits(); track r.name) {
      <details [open]="r.outcome === 'BREACHED'">
        <summary><app-status [value]="r.outcome" /><strong>{{ r.name }}</strong><span class="muted">{{ r.rule === 'AT_MOST' ? 'at most' : 'at least' }} {{ format(r.limit) }}@if (r.breaches) {, {{ r.breaches }} past it}@if (r.warnings) {, {{ r.warnings }} close to it}@if (r.problem) {. {{ r.problem }}}</span></summary>
        @if (r.worst.length) {
          <table><tbody>@for (v of r.worst; track $index) { <tr><th scope="row">{{ v.group ?? 'All rows' }}</th><td [class.past]="$index < r.breaches">{{ format(v.value) }}@if ($index < r.breaches) { <span class="mark"> past the limit</span> } @else if ($index < r.breaches + r.warnings) { <span class="muted"> close to the limit</span> }</td></tr> }</tbody></table>
        }
      </details>
    }
  `,
  styles: `
    summary { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; padding: 6px 0; cursor: pointer; } summary::before { content: '▸'; } [open] > summary::before { content: '▾'; } strong { font-weight: 600; }
    table { margin: 0 0 8px 22px; border-collapse: collapse; } th, td { padding: 3px 16px 3px 0; text-align: left; font-weight: 400; } td { font-variant-numeric: tabular-nums; } .past { font-weight: 600; } .mark { color: var(--mat-sys-error); font-weight: 400; }
  `,
})
export class LimitResults {
  readonly limits = input.required<LimitResult[]>();
  protected readonly format = formatNumber;
}
