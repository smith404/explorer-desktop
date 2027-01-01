// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, ElementRef, inject, input, model } from '@angular/core';

export interface Tab {
  id: string;
  name: string;
  count?: number;
}

/**
 * Tabs for the parts of a page. Each part is a `role="tabpanel"` element whose `aria-labelledby` is `tab-` and the id.
 * Content goes at the right of the tabs.
 */
@Component({
  selector: 'app-tabs',
  template: `
    <div role="tablist" [attr.aria-label]="label()">
      @for (tab of tabs(); track tab.id) {
        <button type="button" role="tab" [id]="'tab-' + tab.id" [attr.aria-selected]="tab.id === selected()" [tabindex]="tab.id === selected() ? 0 : -1"
          (click)="selected.set(tab.id)" (keydown.arrowright)="move($event, 1)" (keydown.arrowleft)="move($event, -1)">{{ tab.name }}@if (tab.count) { <span class="count">{{ tab.count }}</span> }</button>
      }
    </div>
    <ng-content />
  `,
  styles: `
    :host { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; margin-bottom: 16px; border-bottom: 1px solid var(--mat-sys-outline-variant); }
    [role='tablist'] { display: flex; margin: 0 auto -1px 0; }
    button { padding: 10px 16px; border: 0; border-bottom: 3px solid transparent; background: none; color: var(--mat-sys-on-surface-variant); font: var(--mat-sys-title-small); cursor: pointer; }
    button:hover { color: var(--mat-sys-on-surface); }
    button:focus-visible { outline: 2px solid var(--mat-sys-primary); outline-offset: -2px; border-radius: 4px; }
    button[aria-selected='true'] { border-color: var(--mat-sys-primary); color: var(--mat-sys-primary); }
    .count { margin-left: 6px; padding: 1px 7px; border-radius: 9px; background: var(--mat-sys-surface-container-high); font: var(--mat-sys-label-small); }
  `,
})
export class Tabs {
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly tabs = input.required<Tab[]>();
  readonly selected = model.required<string>();
  readonly label = input('Parts of this page');

  protected move(event: Event, by: number): void {
    event.preventDefault();
    const tabs = this.tabs();
    const next = tabs[(tabs.findIndex((t) => t.id === this.selected()) + by + tabs.length) % tabs.length];
    if (next) {
      this.selected.set(next.id);
      this.element.nativeElement.querySelector<HTMLElement>(`#tab-${next.id}`)?.focus();
    }
  }
}
