// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, output } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Content, ContentKind } from '../core/models';
import { QuestionPlayer } from '../questions/question-player';
import { EMPTY_QUESTIONS, Given } from '../questions/questions';
import { FormattedText } from '../shared/formatted-text';
import { Tours } from '../tours/tours';

/** A page as its readers see it. */
@Component({
  selector: 'app-content-view',
  imports: [FormattedText, MatButton, QuestionPlayer],
  template: `
    <h1>{{ content().title || 'Untitled' }}</h1>
    <p class="muted">{{ content().description }}</p>
    @switch (kind()) {
      @case ('LINK') { <a [href]="content().url" target="_blank" rel="noopener noreferrer">{{ content().url }}</a> }
      @case ('TOUR') {
        @if (id()) { <button mat-flat-button type="button" (click)="tours.start({ id: id() })">Start the tour</button> }
        <ol>@for (stop of content().tour?.stops; track $index) { <li>{{ stop.title || 'Stop ' + ($index + 1) }}</li> }</ol>
      }
      @case ('QUESTIONS') { <app-question-player [questions]="content().questions ?? none" [given]="given()" (answered)="answered.emit($event)" /> }
      @default { <app-formatted-text [outline]="true" [text]="content().body" /> }
    }
  `,
  styles: `a { color: var(--mat-sys-primary); }`,
})
export class ContentView {
  protected readonly tours = inject(Tours);
  protected readonly none = EMPTY_QUESTIONS;
  readonly kind = input.required<ContentKind>();
  readonly content = input.required<Content>();
  /** Set for a published page. */
  readonly id = input('');
  readonly given = input<Given>({});
  readonly answered = output<Given>();
}
