// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, resource, signal, untracked } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api, errorText } from '../core/api';
import { Scenario, Schedule } from '../core/models';
import { CopyLink } from '../shared/copy-link';
import { ToolState } from './tool-state';

const DAYS = [
  { id: 'MONDAY', name: 'Mon' }, { id: 'TUESDAY', name: 'Tue' }, { id: 'WEDNESDAY', name: 'Wed' }, { id: 'THURSDAY', name: 'Thu' }, { id: 'FRIDAY', name: 'Fri' }, { id: 'SATURDAY', name: 'Sat' }, { id: 'SUNDAY', name: 'Sun' },
];
const MONTHS_AHEAD = 6;

function usualSchedule(): Schedule {
  const until = new Date();
  until.setMonth(until.getMonth() + MONTHS_AHEAD);
  return { days: DAYS.slice(0, 5).map((d) => d.id), time: '06:00', zone: Intl.DateTimeFormat().resolvedOptions().timeZone, until: until.toISOString().slice(0, 10) };
}

/** Lets people keep their choices under a name, share them, open them again and have them run by themselves. */
@Component({
  selector: 'app-scenario-bar',
  imports: [CopyLink, DatePipe, MatButton],
  template: `
    <div class="row">
      <label>Scenario
        <select (change)="open($any($event.target).value)" data-tour-id="scenario">
          <option value="" [selected]="!current()">{{ all().length ? 'Choose…' : 'None saved yet' }}</option>
          @for (g of groups(); track g.name) { <optgroup [label]="g.name">@for (s of g.items; track s.id) { <option [value]="s.id" [selected]="s.id === current()?.id">{{ s.name }}</option> }</optgroup> }
        </select></label>
      @if (current(); as s) {
        <span class="muted">@if (changed()) { Changed. }@if (s.nextRunAt) { Runs next {{ s.nextRunAt + 'Z' | date }} for {{ s.owner }}. }@if (s.lastProblem) { <span class="error">{{ s.lastProblem }}</span> }</span>
        @if (s.canChange) { <button mat-button type="button" (click)="edit(s)">Edit</button> }
        <app-copy-link [path]="'/tools/' + toolId() + '?scenario=' + s.id" hint="Opens the tool with these choices" />
      }
      <button mat-button type="button" [attr.aria-expanded]="editing()" (click)="edit(null)">Save these choices…</button>
      <span class="spacer"></span>
      @if (state.source()?.privateRuns === false) { <span class="muted">Others can see every run of this tool.</span> } @else {
        @if (late()) { <span class="muted">From your next run on. Others can still see this one, because it was signed off or sent back.</span> }
        <label class="check" title="Only you can find and open your private runs"><input type="checkbox" [checked]="state.privateRun()" (change)="state.setPrivate($any($event.target).checked)" data-tour-id="private-runs" />Private</label>
      }
    </div>
    @if (editing()) {
      <form (submit)="save($event)">
        <label>Name<input type="text" required maxlength="100" [value]="name()" (input)="name.set($any($event.target).value)" /></label>
        <label class="check"><input type="checkbox" [checked]="shared()" (change)="shared.set($any($event.target).checked)" />Others can use it</label>
        <label class="check"><input type="checkbox" [checked]="!!schedule()" (change)="repeat($any($event.target).checked)" />Run it by itself</label>
        @if (schedule(); as plan) {
          <fieldset><legend>When</legend>
            @for (d of days; track d.id) { <label class="check"><input type="checkbox" [checked]="plan.days.includes(d.id)" (change)="toggle(d.id)" />{{ d.name }}</label> }
            <label>At<input type="time" required [value]="plan.time.slice(0, 5)" (change)="setPlan({ time: $any($event.target).value })" /></label>
            <label>Last day<input type="date" required [value]="plan.until" (change)="setPlan({ until: $any($event.target).value })" /></label>
            @if (state.source()?.privateRuns !== false) { <label class="check"><input type="checkbox" [checked]="!!plan.privateRuns" (change)="setPlan({ privateRuns: $any($event.target).checked })" />Keep these runs private</label> }
            <span class="muted">{{ plan.zone }} time. You are told when each run finishes.</span>
          </fieldset>
        }
        <p class="muted">@if (names().length) { Keeps your choices for {{ names().join(', ') }}. Every other field starts as usual, so a field that starts with the latest date uses the latest one each time. } @else { You have not changed anything, so this keeps how the tool starts. }</p>
        <div class="row">
          <button mat-flat-button type="submit" [disabled]="!name().trim() || busy() || (schedule() && !schedule()?.days?.length)">{{ target() ? 'Save changes' : 'Save' }}</button>
          <button mat-button type="button" (click)="editing.set(false)">Close</button>
          @if (target(); as s) { <button mat-button type="button" class="error" [disabled]="busy()" (click)="remove(s)">{{ sure() ? 'Yes, delete it' : 'Delete' }}</button> }
        </div>
      </form>
    }
    @if (error()) { <p class="error" role="alert">{{ error() }}</p> }
  `,
  styles: `
    :host { display: block; margin-bottom: 12px; } label { display: inline-flex; align-items: center; gap: 8px; } p { margin: 0; max-width: 110ch; }
    select, input:not([type='checkbox']) { height: 36px; box-sizing: border-box; padding: 4px 10px; font: inherit; color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; } select { min-width: 200px; max-width: 340px; }
    form { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 20px; margin-top: 8px; padding: 12px 16px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 12px; background: var(--mat-sys-surface-container-lowest); } form > p, form > .row, fieldset { flex: 1 0 100%; box-sizing: border-box; }
    fieldset { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; margin: 0; padding: 6px 12px 10px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; }
  `,
})
export class ScenarioBar {
  private readonly api = inject(Api);
  protected readonly state = inject(ToolState);
  readonly toolId = input.required<string>();
  /** A scenario to start with, from the address. */
  readonly first = input<string>();
  protected readonly days = DAYS;
  protected readonly stored = resource({ params: () => this.toolId(), loader: ({ params }) => this.api.scenarios(params) });
  protected readonly all = computed(() => (this.stored.hasValue() ? this.stored.value() : []));
  protected readonly groups = computed(() => {
    const mine = this.all().filter((s) => s.mine);
    return [{ name: 'Mine', items: mine }, { name: 'Shared', items: this.all().filter((s) => !mine.includes(s) && s.shared) }, { name: 'Other people\u2019s, which run by themselves', items: this.all().filter((s) => !mine.includes(s) && !s.shared) }].filter((g) => g.items.length);
  });
  private readonly chosen = signal<string | null>(null);
  protected readonly current = computed(() => this.all().find((s) => s.id === this.chosen()));
  protected readonly changed = computed(() => !!this.current() && this.state.scenario()?.choices !== JSON.stringify(this.state.changes()));
  protected readonly names = computed(() => Object.keys(this.state.changes()).map((name) => this.state.input(name)?.label || name));
  /** True if the run on show stays visible although the person wants private runs. */
  protected readonly late = computed(() => this.state.privateRun() && !!this.state.run()?.mine && !this.state.run()?.run.privateRun && !this.state.run()?.canBePrivate);
  protected readonly editing = signal(false);
  /** The scenario being edited, or null for a new one. */
  protected readonly target = signal<Scenario | null>(null);
  protected readonly name = signal('');
  protected readonly shared = signal(false);
  protected readonly schedule = signal<Schedule | null>(null);
  protected readonly busy = signal(false);
  protected readonly sure = signal(false);
  protected readonly error = signal('');

  constructor() {
    effect(() => {
      const first = this.first();
      // Choices are checked against lists, so these must have arrived.
      if (first && this.all().some((s) => s.id === first) && this.state.ready() && untracked(this.chosen) === null) {
        untracked(() => this.open(first));
      }
    });
  }

  protected open(id: string): void {
    const scenario = this.all().find((s) => s.id === id);
    this.chosen.set(scenario?.id ?? '');
    this.editing.set(false);
    this.state.fill(scenario?.name ?? null, scenario?.inputs ?? {});
  }

  protected edit(scenario: Scenario | null): void {
    this.target.set(scenario);
    this.name.set(scenario?.name ?? '');
    this.shared.set(scenario?.shared ?? false);
    this.schedule.set(scenario?.schedule ?? null);
    this.sure.set(false);
    this.error.set('');
    this.editing.set(true);
  }

  protected repeat(on: boolean): void {
    this.schedule.set(on ? usualSchedule() : null);
  }

  protected setPlan(change: Partial<Schedule>): void {
    this.schedule.update((s) => (s ? { ...s, ...change } : s));
  }

  protected toggle(day: string): void {
    const days = this.schedule()?.days ?? [];
    this.setPlan({ days: days.includes(day) ? days.filter((d) => d !== day) : [...days, day] });
  }

  protected save(event: Event): Promise<void> {
    event.preventDefault();
    return this.attempt(async () => {
      const content = { name: this.name().trim(), inputs: this.state.changes(), shared: this.shared(), schedule: this.schedule() };
      const target = this.target();
      const id = target ? (await this.api.changeScenario(target.id, content), target.id) : (await this.api.createScenario(this.toolId(), content)).id;
      this.state.fill(content.name, content.inputs);
      this.chosen.set(id);
    });
  }

  protected async remove(scenario: Scenario): Promise<void> {
    if (!this.sure()) {
      this.sure.set(true);
      return;
    }
    await this.attempt(async () => {
      await this.api.deleteScenario(scenario.id);
      this.chosen.set('');
    });
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await action();
      this.editing.set(false);
      this.stored.reload();
    } catch (e) {
      this.error.set(errorText(e));
    } finally {
      this.busy.set(false);
    }
  }
}
