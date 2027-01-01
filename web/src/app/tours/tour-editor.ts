// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Stop, Tour } from '../core/models';
import { RichText } from '../rich-text/rich-text';

export const EMPTY_TOUR: Tour = { automatic: false, adminsOnly: false, stops: [] };

/** Edits who a tour is for and what its stops say. */
@Component({
  selector: 'app-tour-editor',
  imports: [FormsModule, MatButton, MatCheckbox, MatFormField, MatInput, MatLabel, RichText],
  template: `
    <mat-checkbox [ngModel]="tour().automatic" (ngModelChange)="change({ automatic: $event })">Start by itself the first time someone opens the page of the first stop</mat-checkbox>
    <mat-checkbox [ngModel]="tour().adminsOnly" (ngModelChange)="change({ adminsOnly: $event })">Show only to people who edit tools or content</mat-checkbox>
    <div class="row"><h2>Stops</h2><span class="spacer"></span>
      <button mat-button type="button" [disabled]="!tour().stops.length" (click)="tried.emit()">Try it</button>
      <button mat-flat-button type="button" (click)="recorded.emit()">Add stops on the screen</button></div>
    <ol>
      @for (stop of tour().stops; track $index; let i = $index, first = $first, last = $last) {
        <li>
          <p class="muted">{{ stop.target ? 'Points at “' + stop.target.replaceAll('-', ' ') + '” on' : 'Message in the middle of' }} {{ stop.page === '/' ? 'the home page' : stop.page }}</p>
          <div class="row">
            <mat-form-field class="spacer"><mat-label>Heading</mat-label><input matInput maxlength="100" [ngModel]="stop.title" (ngModelChange)="edit(i, { title: $event })" /></mat-form-field>
            <button mat-button type="button" [disabled]="first" [attr.aria-label]="'Move stop ' + (i + 1) + ' up'" (click)="move(i, -1)">Up</button>
            <button mat-button type="button" [disabled]="last" [attr.aria-label]="'Move stop ' + (i + 1) + ' down'" (click)="move(i, 1)">Down</button>
            <button mat-button type="button" [attr.aria-label]="'Remove stop ' + (i + 1)" (click)="remove(i)">Remove</button>
          </div>
          <app-rich-text [compact]="true" [label]="'What to say at stop ' + (i + 1)" [value]="stop.text" (changed)="edit(i, { text: $event })" />
        </li>
      }
    </ol>
    @if (!tour().stops.length) { <p class="muted">No stops yet. Add them by clicking the parts of the pages the tour is about.</p> }
  `,
  styles: `mat-checkbox, app-rich-text { display: block; } app-rich-text { margin-top: 8px; } ol { padding-left: 24px; } li { margin-bottom: 16px; } li::marker { font: var(--mat-sys-title-medium); } p { margin: 0 0 4px; }`,
})
export class TourEditor {
  readonly tour = input.required<Tour>();
  readonly changed = output<Tour>();
  readonly tried = output();
  readonly recorded = output();

  protected change(part: Partial<Tour>): void {
    this.changed.emit({ ...this.tour(), ...part });
  }

  protected edit(index: number, part: Partial<Stop>): void {
    this.change({ stops: this.tour().stops.map((s, i) => (i === index ? { ...s, ...part } : s)) });
  }

  protected move(index: number, by: number): void {
    const stops = [...this.tour().stops];
    stops.splice(index + by, 0, ...stops.splice(index, 1));
    this.change({ stops });
  }

  protected remove(index: number): void {
    this.change({ stops: this.tour().stops.filter((_, i) => i !== index) });
  }
}
