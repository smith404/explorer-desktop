// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { afterNextRender, Component, computed, ElementRef, inject, Injector, input, linkedSignal, output, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { Questions } from '../core/models';
import { FormattedText } from '../shared/formatted-text';
import { Given, walk } from './questions';

/** Asks one question at a time until there is a result. */
@Component({
  selector: 'app-question-player',
  imports: [FormattedText, MatButton, MatCheckbox],
  template: `
    @if (walked().asked.length) {
      <ol class="asked" aria-label="Your answers">
        @for (item of walked().asked; track item.step.id; let i = $index) {
          <li><span class="muted">{{ item.step.title }}</span>&ngsp;<strong>{{ labels(item.chosen) }}</strong>
            <button mat-button type="button" [attr.aria-label]="'Change your answer to: ' + item.step.title" (click)="back(i)">Change</button></li>
        }
      </ol>
    }
    @if (walked().current; as step) {
      <section [class.result]="step.type === 'RESULT'">
        <h2 #heading tabindex="-1">{{ step.title || 'Untitled' }}</h2>
        @if (step.text) { <app-formatted-text [text]="step.text" /> }
        @if (step.type === 'QUESTION') {
          @if (step.several) {
            <p class="muted">Choose all that apply.</p>
            @for (answer of step.answers; track answer.id) {
              <mat-checkbox [checked]="picked().includes(answer.id)" (change)="toggle(answer.id)">{{ answer.label }}</mat-checkbox>
            }
            <button mat-flat-button type="button" [disabled]="!picked().length" (click)="give(step.id, picked())">Continue</button>
          } @else {
            <div class="answers">@for (answer of step.answers; track answer.id) { <button type="button" (click)="give(step.id, [answer.id])">{{ answer.label || 'Answer without text' }}</button> }</div>
          }
        }
      </section>
    } @else { <p class="muted">Nothing comes after this answer yet.</p> }
    @if (walked().asked.length) { <button mat-stroked-button type="button" (click)="back(0)">Start again</button> }
  `,
  styles: `
    .asked { margin: 0 0 16px; padding: 0; list-style: none; } .asked li { border-bottom: 1px solid var(--mat-sys-outline-variant); }
    section { margin: 16px 0; padding: 16px 24px 24px; border-radius: 12px; background: var(--mat-sys-surface-container-low); }
    .result { border: 2px solid var(--mat-sys-primary); }
    h2 { margin: 0 0 8px; font: var(--mat-sys-title-large); outline: none; }
    .answers { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 12px; margin-top: 16px; }
    .answers button { padding: 16px; border: 1px solid var(--mat-sys-outline); border-radius: 12px; background: var(--mat-sys-surface-container-lowest); color: inherit; font: var(--mat-sys-title-small); text-align: left; cursor: pointer; }
    .answers button:hover, .answers button:focus-visible { border-color: var(--mat-sys-primary); background: var(--mat-sys-secondary-container); }
    mat-checkbox { display: block; } mat-checkbox + button { margin-top: 12px; }
  `,
})
export class QuestionPlayer {
  private readonly injector = inject(Injector);
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  readonly questions = input.required<Questions>();
  readonly given = input.required<Given>();
  readonly answered = output<Given>();
  protected readonly walked = computed(() => walk(this.questions(), this.given()));
  /** Boxes that are ticked but not sent yet. */
  protected readonly picked = linkedSignal<string | undefined, string[]>({ source: () => this.walked().current?.id, computation: () => [] });

  protected labels(answers: { label: string }[]): string {
    return answers.map((a) => a.label).join(', ');
  }

  protected toggle(id: string): void {
    this.picked.update((all) => (all.includes(id) ? all.filter((a) => a !== id) : [...all, id]));
  }

  protected give(question: string, answers: string[]): void {
    this.move({ ...this.used(this.walked().asked.length), [question]: answers });
  }

  protected back(index: number): void {
    this.move(this.used(index));
  }

  private used(count: number): Given {
    return Object.fromEntries(this.walked().asked.slice(0, count).map(({ step, chosen }) => [step.id, chosen.map((a) => a.id)]));
  }

  private move(given: Given): void {
    this.answered.emit(given);
    // The button that was pressed is gone, so the keyboard moves on to the next question.
    afterNextRender(() => this.heading()?.nativeElement.focus(), { injector: this.injector });
  }
}
