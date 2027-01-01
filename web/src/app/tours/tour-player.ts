// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, effect, ElementRef, inject, signal, untracked, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Stop } from '../core/models';
import { FormattedText } from '../shared/formatted-text';
import { Box, place } from './place';
import { parts, reveal, Tours } from './tours';

const MARGIN = 6;
const same = (a: object | undefined, b: object | undefined): boolean => JSON.stringify(a) === JSON.stringify(b);

/** Shows the current stop of a guided tour beside the part of the page it is about. The page can still be used. */
@Component({
  selector: 'app-tour-player',
  imports: [FormattedText, MatButton],
  template: `
    @if (tours.playing(); as tour) {
      @if (part(); as p) {
        <div class="spot" [style.left.px]="p.left" [style.top.px]="p.top" [style.width.px]="p.width" [style.height.px]="p.height"></div>
      } @else { <div class="shade"></div> }
      @for (stop of [tour.stops[tour.index]]; track stop) {
        <section #card class="card" role="dialog" aria-labelledby="tour-title" aria-describedby="tour-text" tabindex="-1"
          [style.left.px]="position().left" [style.top.px]="position().top" (keydown.escape)="tours.end(false)">
          <h2 id="tour-title">{{ stop?.title || tour.title }}</h2>
          <app-formatted-text id="tour-text" [text]="stop?.text ?? ''" />
          <div class="row">
            <span class="muted">{{ tour.index + 1 }} of {{ tour.stops.length }}</span><span class="spacer"></span>
            @if (tour.index < tour.stops.length - 1) { <button mat-button type="button" (click)="tours.end(false)">Close</button> }
            @if (tour.index > 0) { <button mat-button type="button" (click)="tours.move(-1)">Back</button> }
            <button mat-flat-button type="button" (click)="tours.move(1)">{{ tour.index < tour.stops.length - 1 ? 'Next' : 'Finish' }}</button>
          </div>
        </section>
      }
    }
  `,
  styles: `
    .spot, .shade { position: fixed; z-index: 1100; pointer-events: none; }
    .shade { inset: 0; background: rgb(0 0 0 / 40%); }
    .spot { border-radius: 8px; box-shadow: 0 0 0 200vmax rgb(0 0 0 / 40%); outline: 2px solid var(--mat-sys-primary); }
    .card {
      position: fixed; z-index: 1101; box-sizing: border-box; width: min(360px, calc(100vw - 28px)); max-height: calc(100vh - 28px); overflow-y: auto; padding: 16px 20px;
      border-radius: 12px; background: var(--mat-sys-surface-container-lowest); color: var(--mat-sys-on-surface); box-shadow: var(--mat-sys-level3);
    }
    .card:focus { outline: none; }
    h2 { margin: 0; }
  `,
})
export class TourPlayer {
  protected readonly tours = inject(Tours);
  private readonly card = viewChild<ElementRef<HTMLElement>>('card');
  protected readonly part = signal<Box | undefined>(undefined, { equal: same });
  protected readonly position = signal({ left: 0, top: 0 }, { equal: same });
  private before: Element | null = null;

  constructor() {
    effect((cleanUp) => {
      const stop = this.tours.stop();
      if (stop) {
        cleanUp(this.follow(stop));
      }
    });
    // Each stop is a new card, so that screen readers read it out.
    effect(() => {
      const card = this.card()?.nativeElement;
      untracked(() => {
        if (card) {
          this.before ??= document.activeElement;
          card.focus({ preventScroll: true });
        } else if (this.before) {
          (this.before as HTMLElement).focus({ preventScroll: true });
          this.before = null;
        }
      });
    });
  }

  /** Keeps up with a page that is loading, scrolling or changing. Returns a function that stops it. */
  private follow(stop: Stop): () => void {
    let frame = 0;
    let shown = false;
    const look = (): void => {
      const element = stop.target && this.tours.path() === stop.page ? parts().find((e) => e.dataset['tourId'] === stop.target) : undefined;
      if (!element && !shown && stop.target) {
        reveal(stop.target);
      }
      if (element && !shown) {
        shown = true;
        const { top, bottom } = element.getBoundingClientRect();
        if (top < 0 || bottom > innerHeight) {
          element.scrollIntoView({ block: bottom - top > innerHeight ? 'start' : 'center' });
        }
      }
      const box = element?.getBoundingClientRect();
      const part = box && { left: box.left - MARGIN, top: box.top - MARGIN, width: box.width + 2 * MARGIN, height: box.height + 2 * MARGIN };
      this.part.set(part);
      const card = this.card()?.nativeElement;
      if (card) {
        this.position.set(place(part, { width: card.offsetWidth, height: card.offsetHeight }, { width: document.documentElement.clientWidth, height: innerHeight }));
      }
      frame = requestAnimationFrame(look);
    };
    untracked(look);
    return () => cancelAnimationFrame(frame);
  }
}
