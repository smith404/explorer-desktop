// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, HostListener, inject, linkedSignal, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Stop } from '../core/models';
import { RichText } from '../rich-text/rich-text';
import { Box } from './place';
import { parts, Tours } from './tours';

/** Lets an admin make a tour by clicking the parts of the pages it is about. */
@Component({
  selector: 'app-tour-recorder',
  imports: [FormsModule, MatButton, MatFormField, MatInput, MatLabel, RichText],
  template: `
    @if (tours.recording(); as recording) {
      @if (picking() && !draft()) { <div class="shield" (pointermove)="point($event)" (pointerleave)="outline.set(undefined)" (pointerup)="pick($event)"></div> }
      @if (outline(); as box) { <div class="outline" [style.left.px]="box.left" [style.top.px]="box.top" [style.width.px]="box.width" [style.height.px]="box.height"></div> }
      <section class="bar" aria-label="Tour builder">
        @if (draft(); as stop) {
          <form (ngSubmit)="add()">
            <strong>Stop {{ recording.stops.length + 1 }}</strong>&ngsp;<span class="muted">{{ stop.target ? 'about “' + stop.target.replaceAll('-', ' ') + '”' : 'with no part of the page' }}</span>
            <app-rich-text [compact]="true" label="What to say" [value]="stop.text" (changed)="edit({ text: $event })" />
            <div class="row">
              <mat-form-field class="spacer"><mat-label>Heading</mat-label><input matInput name="title" maxlength="100" [ngModel]="stop.title" (ngModelChange)="edit({ title: $event })" /></mat-form-field>
              <button mat-button type="button" (click)="draft.set(undefined)">Cancel</button>
              <button mat-flat-button type="submit" [disabled]="!stop.text">Add stop</button>
            </div>
          </form>
        } @else {
          <div class="row">
            <span role="status">{{ recording.stops.length === 1 ? '1 stop' : recording.stops.length + ' stops' }}.
              {{ picking() ? 'Click the part of the page that the next stop is about.' : 'Go to the page you want, then pick a part of it.' }}</span>
            <span class="spacer"></span>
            <button mat-stroked-button type="button" (click)="switchMode()">{{ picking() ? 'Use the page' : 'Pick a part' }}</button>
            <select aria-label="Choose a part from a list" #list (focus)="names.set(find())" (pointerdown)="names.set(find())" (change)="choose(list.value); list.value = ''">
              <option value="">Choose from a list</option>
              @for (name of names(); track name) { <option [value]="name">{{ name.replaceAll('-', ' ') }}</option> }
            </select>
            <button mat-button type="button" (click)="choose('')">Message only</button>
            <button mat-flat-button type="button" (click)="tours.finishRecording()">Done</button>
          </div>
        }
      </section>
    }
  `,
  styles: `
    .shield { position: fixed; inset: 0; z-index: 1100; cursor: crosshair; }
    .outline { position: fixed; z-index: 1101; pointer-events: none; outline: 3px solid var(--mat-sys-primary); border-radius: 4px; background: color-mix(in srgb, var(--mat-sys-primary) 12%, transparent); }
    .bar {
      position: fixed; z-index: 1102; left: 50%; bottom: 16px; transform: translateX(-50%); width: min(920px, calc(100vw - 32px)); box-sizing: border-box; padding: 12px 16px;
      border-radius: 12px; background: var(--mat-sys-surface-container-lowest); color: var(--mat-sys-on-surface); border: 1px solid var(--mat-sys-outline); box-shadow: var(--mat-sys-level3);
    }
    app-rich-text { display: block; max-height: 40vh; margin: 8px 0; overflow-y: auto; }
    select { height: 36px; max-width: 180px; padding: 0 8px; font: inherit; color: inherit; background: transparent; border: 1px solid var(--mat-sys-outline); border-radius: 8px; }
  `,
})
export class TourRecorder {
  protected readonly tours = inject(Tours);
  /** While picking, clicks choose a part of the page. Otherwise they work as usual. */
  protected readonly picking = linkedSignal(() => !!this.recordingId());
  private readonly recordingId = computed(() => this.tours.recording()?.id);
  protected readonly draft = signal<Stop | undefined>(undefined);
  protected readonly outline = signal<Box | undefined>(undefined);
  protected readonly names = signal<string[]>([]);

  protected find(): string[] {
    return [...new Set(parts().map((e) => e.dataset['tourId'] ?? ''))];
  }

  private under(event: MouseEvent): HTMLElement | undefined {
    return document.elementsFromPoint(event.clientX, event.clientY).map((e) => e.closest<HTMLElement>('[data-tour-id]')).find((e) => !!e) ?? undefined;
  }

  private show(element: HTMLElement | undefined): void {
    this.outline.set(element?.getBoundingClientRect());
  }

  protected point(event: MouseEvent): void {
    this.show(this.under(event));
  }

  /** The list in the bar does the same for people who use a keyboard. */
  protected pick(event: MouseEvent): void {
    const target = this.under(event)?.dataset['tourId'];
    if (target) {
      this.choose(target);
    }
  }

  protected choose(target: string): void {
    this.show(parts().find((e) => e.dataset['tourId'] === target));
    this.draft.set({ page: this.tours.path(), target, title: '', text: '' });
  }

  protected switchMode(): void {
    this.outline.set(undefined);
    this.picking.update((p) => !p);
  }

  /** Builds on the latest text, because two changes can come before the page is drawn again. */
  protected edit(part: Partial<Stop>): void {
    this.draft.update((stop) => stop && { ...stop, ...part });
  }

  protected add(): void {
    const stop = this.draft();
    if (stop?.text) {
      this.tours.add(stop);
      this.draft.set(undefined);
      this.outline.set(undefined);
    }
  }

  @HostListener('window:beforeunload', ['$event'])
  protected warn(event: BeforeUnloadEvent): void {
    if (this.tours.recording()?.stops.length) {
      event.preventDefault();
    }
  }
}
