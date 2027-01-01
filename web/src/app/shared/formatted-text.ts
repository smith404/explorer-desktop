// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { afterRenderEffect, Component, computed, effect, ElementRef, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { Images } from './images';

const PICTURE = /src="image:([\w-]{1,64})"/g;
const EMPTY = 'data:image/gif;base64,R0lGODlhAQABAAAAACwAAAAAAQABAAA=';

/** Shows HTML. Angular removes scripts and other unsafe HTML from what is bound to innerHTML. */
@Component({
  selector: 'app-formatted-text',
  template: `
    @if (outline() && headings().length > 2) {
      <nav aria-label="On this page"><strong>On this page</strong>
        @for (heading of headings(); track $index) { <button type="button" (click)="go($index)">{{ heading }}</button> }</nav>
    }
    <div class="rich" #text [innerHTML]="html()"></div>
  `,
  styles: `
    nav { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; margin: 16px 0; padding: 12px 16px; border-radius: 8px; background: var(--mat-sys-surface-container); }
    nav button { padding: 0; border: 0; background: none; color: var(--mat-sys-primary); font: inherit; text-align: left; cursor: pointer; }
    nav button:hover { text-decoration: underline; }
  `,
  host: { '(click)': 'follow($event)' },
})
export class FormattedText {
  private readonly router = inject(Router);
  private readonly images = inject(Images);
  private readonly element = viewChild.required<ElementRef<HTMLElement>>('text');
  readonly text = input.required<string>();
  /** List the headings of a long text at the top. */
  readonly outline = input(false);
  protected readonly html = computed(() => this.text().replace(PICTURE, (_, id: string) => `src="${this.images.shown(id) || EMPTY}"`));
  protected readonly headings = computed(() =>
    [...new DOMParser().parseFromString(this.text(), 'text/html').querySelectorAll('h2')].map((h) => h.textContent ?? ''));

  constructor() {
    effect(() => {
      for (const [, id] of this.text().matchAll(PICTURE)) {
        void this.images.load(id ?? '');
      }
    });
    afterRenderEffect(() => {
      this.html();
      this.element().nativeElement.querySelectorAll<HTMLAnchorElement>('a[href^="http"]').forEach((link) => {
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
      });
    });
  }

  protected go(index: number): void {
    this.element().nativeElement.querySelectorAll('h2')[index]?.scrollIntoView({ behavior: 'smooth' });
  }

  /** Opens links inside the application without loading it again. */
  protected follow(event: MouseEvent): void {
    const path = (event.target as Element).closest('a')?.getAttribute('href');
    if (path && /^\/(?!\/)/.test(path) && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
      event.preventDefault();
      void this.router.navigateByUrl(path);
    }
  }
}
