// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { afterNextRender, Component, computed, ElementRef, inject, input, linkedSignal, output, resource, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Api } from '../core/api';

export interface Link {
  href: string;
  /** Shown if no text was selected. */
  text: string;
  button: boolean;
}

const ADDRESS = /^(https?:\/\/|mailto:|\/)/i;

/** Asks where a link leads: a web address, or something in the application found by name. */
@Component({
  selector: 'app-link-picker',
  imports: [FormsModule, MatButton, MatCheckbox, MatFormField, MatInput, MatLabel],
  template: `
    <div class="row">
      <mat-form-field class="spacer"><mat-label>Paste a web address, or search for a tool or page</mat-label>
        <input #box matInput name="link" [ngModel]="text()" (ngModelChange)="text.set($event)" (keydown.enter)="$event.preventDefault(); useAddress()" (keydown.escape)="closed.emit()" /></mat-form-field>
      <mat-checkbox [(ngModel)]="button">Show as a button</mat-checkbox>
      <button mat-flat-button type="button" [disabled]="!address()" (click)="useAddress()">Use this address</button>
      @if (href()) { <button mat-button type="button" (click)="removed.emit()">Remove the link</button> }
      <button mat-button type="button" (click)="closed.emit()">Cancel</button>
    </div>
    @if (hits.hasValue()) {
      <ul>
        @for (hit of hits.value(); track hit.link) { <li><button type="button" (click)="chosen.emit({ href: hit.link, text: hit.name, button: button() })">{{ hit.name }} <span class="muted">{{ hit.description }}</span></button></li> }
        @empty { <li class="muted">Nothing matches. Only published pages and tools in production can be found.</li> }
      </ul>
    }
  `,
  styles: `
    :host { display: block; padding: 12px; border-bottom: 1px solid var(--mat-sys-outline-variant); background: var(--mat-sys-surface-container-low); }
    ul { margin: 0; padding: 0; list-style: none; }
    li button { width: 100%; padding: 6px 8px; border: 0; background: none; color: inherit; font: inherit; text-align: left; cursor: pointer; }
    li button:hover, li button:focus-visible { background: var(--mat-sys-surface-container-high); }
  `,
})
export class LinkPicker {
  private readonly api = inject(Api);
  private readonly box = viewChild.required<ElementRef<HTMLInputElement>>('box');
  /** Where the link leads now, if there is one. */
  readonly href = input('');
  readonly chosen = output<Link>();
  readonly removed = output();
  readonly closed = output();
  protected readonly text = linkedSignal(() => this.href());
  protected readonly button = signal(false);
  protected readonly address = computed(() => {
    const text = this.text().trim();
    return ADDRESS.test(text) ? text : /^[\w-]+(\.[\w-]+)+(\/\S*)?$/.test(text) ? `https://${text}` : '';
  });
  protected readonly hits = resource({
    params: () => (this.text().trim().length > 1 && !this.address() ? this.text().trim() : undefined),
    loader: ({ params }) => this.api.search(params),
  });

  constructor() {
    afterNextRender(() => this.box().nativeElement.focus());
  }

  protected useAddress(): void {
    const href = this.address();
    if (href) {
      this.chosen.emit({ href, text: href, button: this.button() });
    }
  }
}
