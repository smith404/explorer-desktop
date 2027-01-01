// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

export interface Crumb {
  name: string;
  link: string | unknown[];
}

/**
 * The top of every page: where it belongs, its name, and what can be done with it. Content goes on the right, and
 * content marked `badge` beside the name.
 */
@Component({
  selector: 'app-page-header',
  imports: [RouterLink],
  host: { '[class.bare]': '!title()' },
  template: `
    @if (crumbs().length) {
      <nav aria-label="Breadcrumb">@for (crumb of crumbs(); track crumb.name) { @if (!$first) { <span aria-hidden="true">/</span> }<a [routerLink]="crumb.link">{{ crumb.name }}</a> }</nav>
    }
    <div class="line">
      @if (title()) { <h1>{{ title() }}</h1> }
      <ng-content select="[badge]" />
      <div class="actions"><ng-content /></div>
    </div>
    @if (about()) { <p>{{ about() }}</p> }
  `,
  styles: `
    :host { display: block; margin-bottom: 20px; }
    :host(.bare) { display: flex; align-items: center; .line { flex: 1; } }
    nav { display: flex; gap: 6px; margin-bottom: 2px; font: var(--mat-sys-body-small); color: var(--mat-sys-on-surface-variant); }
    .line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; min-height: 40px; }
    h1 { margin: 0; overflow-wrap: anywhere; }
    .actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-left: auto; }
    p { margin: 4px 0 0; color: var(--mat-sys-on-surface-variant); max-width: 130ch; }
  `,
})
export class PageHeader {
  readonly title = input('');
  readonly crumbs = input<Crumb[]>([]);
  readonly about = input('');
}
