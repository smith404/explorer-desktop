// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, input, linkedSignal, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Answer, Condition, GuideStep, Questions, Rule } from '../core/models';
import { RichText } from '../rich-text/rich-text';
import { newId, newStep } from './questions';

const NEW_QUESTION = '+QUESTION';
const NEW_RESULT = '+RESULT';

/** Edits questions, their answers and what each answer leads to. */
@Component({
  selector: 'app-question-editor',
  imports: [FormsModule, MatButton, MatCheckbox, MatFormField, MatInput, MatLabel, MatOption, MatSelect, RichText],
  template: `
    <div class="columns">
      <nav aria-label="Questions and results">
        <ol>
          @for (step of steps(); track step.id; let i = $index) {
            <li><button type="button" [class.result]="step.type === 'RESULT'" [attr.aria-current]="step.id === selected()?.id ? 'step' : null" (click)="open.set(step.id)">
              <span class="kind">{{ i === 0 ? 'Starts here' : step.type === 'RESULT' ? 'Result' : 'Question' }}</span>
              <span>{{ step.title || 'Untitled' }}</span>
              @if (leadsTo(step); as names) { <span class="muted">→ {{ names }}</span> }
            </button></li>
          }
        </ol>
        <button mat-stroked-button type="button" (click)="open.set(add('QUESTION'))">Add question</button>
        <button mat-stroked-button type="button" (click)="open.set(add('RESULT'))">Add result</button>
      </nav>
      @if (selected(); as step) {
        <section [attr.aria-label]="step.title || 'Untitled'">
          <div class="row"><span class="spacer muted">{{ step.type === 'RESULT' ? 'A result ends the guide.' : 'People see this question by itself.' }}</span>
            <button mat-button type="button" [disabled]="index() < 1" (click)="move(-1)">{{ index() === 1 && step.type === 'QUESTION' ? 'Make this the start' : 'Move up' }}</button>
            <button mat-button type="button" [disabled]="index() === steps().length - 1" (click)="move(1)">Move down</button>
            <button mat-button type="button" (click)="remove()">Remove</button></div>
          <mat-form-field class="wide"><mat-label>{{ step.type === 'RESULT' ? 'Result' : 'Question' }}</mat-label>
            <input matInput maxlength="200" [ngModel]="step.title" (ngModelChange)="edit({ title: $event })" /></mat-form-field>
          @for (id of [step.id]; track id) {
            <app-rich-text [compact]="true" [label]="step.type === 'RESULT' ? 'What to do' : 'More about the question'" [value]="step.text" (changed)="edit({ text: $event })" />
          }
          @if (step.type === 'QUESTION') {
            <h2>Answers</h2>
            <mat-checkbox [ngModel]="step.several" (ngModelChange)="edit({ several: $event })">People can choose more than one</mat-checkbox>
            @for (answer of step.answers; track answer.id; let i = $index) {
              <div class="row">
                <mat-form-field class="spacer"><mat-label>Answer {{ i + 1 }}</mat-label><input matInput maxlength="200" [ngModel]="answer.label" (ngModelChange)="editAnswer(i, { label: $event })" /></mat-form-field>
                @if (!step.several) {
                  <mat-form-field><mat-label>Leads to</mat-label>
                    <mat-select [ngModel]="answer.next" (ngModelChange)="editAnswer(i, { next: target($event) })">
                      <mat-option [value]="null">Same as the question</mat-option>
                      @for (option of targets(); track option.id) { <mat-option [value]="option.id">{{ option.name }}</mat-option> }
                    </mat-select></mat-form-field>
                }
                <button mat-button type="button" [attr.aria-label]="'Remove answer ' + (i + 1)" (click)="edit({ answers: without(step.answers, i) })">Remove</button>
              </div>
            }
            <button mat-button type="button" (click)="addAnswer(step)">Add answer</button>
            <mat-form-field class="wide"><mat-label>{{ step.several ? 'Leads to' : 'Where answers lead if they do not say' }}</mat-label>
              <mat-select [ngModel]="step.next" (ngModelChange)="edit({ next: target($event) })">
                <mat-option [value]="null">Not set</mat-option>
                @for (option of targets(); track option.id) { <mat-option [value]="option.id">{{ option.name }}</mat-option> }
              </mat-select></mat-form-field>

            <h2>Depending on several answers</h2>
            <p class="muted">Use these when the next question depends on earlier answers, or on a combination. They are checked in order, before the answers above, and the first that fits is used.</p>
            @for (rule of step.rules; track $index; let r = $index) {
              <fieldset><legend>Rule {{ r + 1 }}</legend>
                @for (condition of rule.when; track $index; let c = $index) {
                  <div class="row">
                    <span class="word">{{ c ? 'and' : 'If' }}</span>
                    <mat-form-field class="spacer"><mat-label>Question</mat-label>
                      <mat-select [ngModel]="condition.question" (ngModelChange)="editCondition(r, c, { question: $event, answers: [] })">
                        @for (q of questionSteps(); track q.id) { <mat-option [value]="q.id">{{ q.title || 'Untitled' }}</mat-option> }
                      </mat-select></mat-form-field>
                    <mat-form-field class="match"><mat-label>Was answered with</mat-label>
                      <mat-select [ngModel]="condition.match" (ngModelChange)="editCondition(r, c, { match: $event })">
                        <mat-option value="ANY">any of</mat-option><mat-option value="ALL">all of</mat-option><mat-option value="NONE">none of</mat-option>
                      </mat-select></mat-form-field>
                    <mat-form-field class="spacer"><mat-label>Answers</mat-label>
                      <mat-select multiple [ngModel]="condition.answers" (ngModelChange)="editCondition(r, c, { answers: $event })">
                        @for (answer of answersOf(condition.question); track answer.id) { <mat-option [value]="answer.id">{{ answer.label || 'Answer without text' }}</mat-option> }
                      </mat-select></mat-form-field>
                    <button mat-button type="button" [disabled]="rule.when.length === 1" (click)="editRule(r, { when: without(rule.when, c) })">Remove</button>
                  </div>
                }
                <div class="row">
                  <button mat-button type="button" (click)="editRule(r, { when: [...rule.when, condition(step.id)] })">And also…</button><span class="spacer"></span>
                  <mat-form-field><mat-label>then go to</mat-label>
                    <mat-select [ngModel]="rule.next" (ngModelChange)="editRule(r, { next: target($event) })">
                      @for (option of targets(); track option.id) { <mat-option [value]="option.id">{{ option.name }}</mat-option> }
                    </mat-select></mat-form-field>
                  <button mat-button type="button" (click)="edit({ rules: without(step.rules, r) })">Remove rule</button>
                </div>
              </fieldset>
            }
            <button mat-button type="button" (click)="edit({ rules: [...step.rules, { when: [condition(step.id)], next: null }] })">Add rule</button>
          }
        </section>
      }
    </div>
  `,
  styles: `
    .columns { display: grid; grid-template-columns: 280px 1fr; gap: 24px; }
    nav ol { margin: 0 0 12px; padding: 0; list-style: none; }
    nav li button { display: flex; flex-direction: column; gap: 2px; width: 100%; margin-bottom: 8px; padding: 10px 14px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; background: none; color: inherit; font: inherit; text-align: left; cursor: pointer; }
    nav li button.result { border-left: 4px solid var(--mat-sys-primary); }
    nav li button[aria-current] { background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    nav > button { margin: 0 8px 8px 0; }
    .kind { font: var(--mat-sys-label-small); }
    .wide { width: 100%; } app-rich-text { display: block; }
    .word { min-width: 28px; } .match { width: 150px; }
    fieldset { margin: 0 0 12px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; }
    .row { gap: 8px; margin-bottom: 12px; } section > .row:first-child { margin-top: -6px; } .wide { margin: 4px 0 12px; }
    @media (max-width: 900px) { .columns { grid-template-columns: 1fr; } }
  `,
})
export class QuestionEditor {
  readonly questions = input.required<Questions>();
  readonly changed = output<Questions>();
  protected readonly steps = computed(() => this.questions().steps);
  protected readonly open = linkedSignal<GuideStep[], string | undefined>({
    source: this.steps, computation: (steps, before) => (steps.some((s) => s.id === before?.value) ? before?.value : steps[0]?.id),
  });
  protected readonly index = computed(() => this.steps().findIndex((s) => s.id === this.open()));
  protected readonly selected = computed(() => this.steps()[this.index()]);
  protected readonly questionSteps = computed(() => this.steps().filter((s) => s.type === 'QUESTION'));
  protected readonly targets = computed(() => [
    ...this.steps().filter((s) => s.id !== this.open()).map((s) => ({ id: s.id, name: `${s.type === 'RESULT' ? 'Result' : 'Question'}: ${s.title || 'Untitled'}` })),
    { id: NEW_QUESTION, name: 'New question…' }, { id: NEW_RESULT, name: 'New result…' },
  ]);
  /** Includes a step that was added a moment ago and is not in the input yet. */
  private latest?: GuideStep[];

  private change(steps: GuideStep[]): void {
    this.latest = steps;
    this.changed.emit({ steps });
    queueMicrotask(() => (this.latest = undefined));
  }

  protected leadsTo(step: GuideStep): string {
    const ids = [...step.rules.map((r) => r.next), ...(step.several ? [] : step.answers.map((a) => a.next)), step.next];
    return this.steps().filter((s) => ids.includes(s.id)).map((s) => s.title || 'Untitled').join(', ');
  }

  protected without<T>(items: T[], index: number): T[] {
    return items.filter((_, i) => i !== index);
  }

  protected add(type: GuideStep['type']): string {
    const steps = this.latest ?? this.steps();
    const step = newStep(type, steps);
    this.change([...steps, step]);
    return step.id;
  }

  /** The chosen step, after making it if it is to be a new one. */
  protected target(id: string | null): string | null {
    return id === NEW_QUESTION ? this.add('QUESTION') : id === NEW_RESULT ? this.add('RESULT') : id;
  }

  protected edit(part: Partial<GuideStep>): void {
    const id = this.open();
    this.change((this.latest ?? this.steps()).map((s) => (s.id === id ? { ...s, ...part } : s)));
  }

  protected editAnswer(index: number, part: Partial<Answer>): void {
    this.edit({ answers: this.selected()?.answers.map((a, i) => (i === index ? { ...a, ...part } : a)) ?? [] });
  }

  protected addAnswer(step: GuideStep): void {
    this.edit({ answers: [...step.answers, { id: newId('a', step.answers.map((a) => a.id)), label: '', next: null }] });
  }

  protected answersOf(question: string): Answer[] {
    return this.steps().find((s) => s.id === question)?.answers ?? [];
  }

  protected condition(question: string): Condition {
    return { question, answers: [], match: 'ANY' };
  }

  protected editRule(index: number, part: Partial<Rule>): void {
    this.edit({ rules: this.selected()?.rules.map((r, i) => (i === index ? { ...r, ...part } : r)) ?? [] });
  }

  protected editCondition(rule: number, index: number, part: Partial<Condition>): void {
    this.editRule(rule, { when: this.selected()?.rules[rule]?.when.map((c, i) => (i === index ? { ...c, ...part } : c)) ?? [] });
  }

  protected move(by: number): void {
    const steps = [...this.steps()];
    steps.splice(this.index() + by, 0, ...steps.splice(this.index(), 1));
    this.change(steps);
  }

  /** Also clears everything that led to the step. */
  protected remove(): void {
    const id = this.open();
    const kept = (next: string | null): string | null => (next === id ? null : next);
    this.change(this.steps().filter((s) => s.id !== id).map((s) => ({
      ...s, next: kept(s.next), answers: s.answers.map((a) => ({ ...a, next: kept(a.next) })),
      rules: s.rules.map((r) => ({ next: kept(r.next), when: r.when.filter((c) => c.question !== id) })).filter((r) => r.when.length),
    })));
  }
}
