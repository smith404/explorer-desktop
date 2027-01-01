// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, effect, inject, Injectable, InjectionToken, linkedSignal, resource, signal } from '@angular/core';
import { Api, errorText } from '../core/api';
import { InputValues, ListItem, RunDetail, StepSpec, ToolReview } from '../core/models';
import { FlowState } from '../flow/flow-state';
import { ToolState } from '../tool-ui/tool-state';
import { advise, Finding, Trial } from './advice';
import { DesignState } from './design-state';

/** How long to wait for someone to stop typing. */
export const TYPING_MS = new InjectionToken<number>('typing', { factory: () => 400 });

interface Choices extends Trial {
  values: InputValues;
}

/** Text to point out in the step on show. */
export interface Spot {
  step: string;
  line?: number | undefined;
  from?: number;
  to?: number;
}

/** Follows the tool as it is built: what each choice leads to, and what could be better. */
@Injectable()
export class Reviewer {
  private readonly api = inject(Api);
  private readonly typing = inject(TYPING_MS);
  private readonly design = inject(DesignState);
  private readonly state = inject(ToolState);
  private readonly flow = inject(FlowState);

  /** The choices to look at: those made on the page, and two that show what most often goes wrong. */
  readonly trials = computed<Choices[]>(() => [
    { id: 'now', name: 'Chosen now', values: this.state.values() },
    // Until the lists arrive there is nothing to choose.
    ...(this.state.ready() ? [{ id: 'least', name: 'Only what is required', values: this.state.trial(false) }, { id: 'most', name: 'Everything filled in', values: this.state.trial(true) }] : []),
  ]);
  readonly trialId = signal('now');
  readonly trial = computed(() => this.trials().find((t) => t.id === this.trialId()) ?? (this.trials()[0] as Choices));

  readonly steps = computed<StepSpec[]>(() => this.design.definition()?.steps ?? []);
  /** The step whose text is on show. */
  readonly step = computed(() => this.steps().find((s) => s.id === this.flow.selectedId()) ?? this.steps()[0]);
  readonly spot = signal<Spot | null>(null);
  /** Where the cursor is in a step's text, if that step is on show. */
  cursorIn: (step: string) => number | undefined = () => undefined;

  private readonly answer = resource({
    params: () => {
      const definition = this.design.definition();
      return definition ? { definition, cases: this.trials().map((t) => t.values), run: this.finishedRun() } : undefined;
    },
    loader: async ({ params: { definition, cases, run }, abortSignal }) => {
      await new Promise((done) => setTimeout(done, this.typing));
      return abortSignal.aborted ? undefined : this.api.review(definition, cases, run);
    },
  });
  /** The latest answer. It stays while a new one is on its way, so that the page does not flicker. */
  readonly review = linkedSignal<ToolReview | undefined, ToolReview | undefined>({
    source: () => (this.answer.hasValue() ? this.answer.value() : undefined), computation: (now, before) => now ?? before?.value,
  });
  readonly problem = computed(() => (this.answer.error() ? errorText(this.answer.error()) : ''));
  private readonly finishedRun = computed(() => (this.state.run()?.steps.some((s) => s.status === 'SUCCEEDED') ? (this.state.run()?.run.id ?? null) : null));

  /** The latest run that finished well. It still shows what columns steps have after a run that failed. */
  readonly lastGood = signal<RunDetail | undefined>(undefined);

  constructor() {
    effect(() => {
      const run = this.state.run();
      if (run?.run.status === 'SUCCEEDED') {
        this.lastGood.set(run);
      }
    });
  }

  private readonly lists = computed(() => {
    const lists: Record<string, ListItem[]> = {};
    for (const input of this.design.inputs()) {
      const choices = this.state.listStatus(input);
      if (input.list && choices && !choices.loading && !choices.problem) {
        lists[input.list] = choices.items;
      }
    }
    return lists;
  });
  readonly findings = computed<Finding[]>(() => {
    const definition = this.design.definition();
    return definition ? advise({ definition, review: this.review(), trials: this.trials(), lists: this.lists() }) : [];
  });

  /** What the choices on show lead to in one step. */
  outcome(step: string) {
    const index = this.trials().findIndex((t) => t.id === this.trial().id);
    return this.review()?.cases[index]?.steps.find((s) => s.stepId === step);
  }

  /** What is wrong with a set of choices, if anything. What still waits for a test is not wrong. */
  trouble(trial: string): string {
    const result = this.review()?.cases[this.trials().findIndex((t) => t.id === trial)];
    return result?.problem ?? result?.steps.find((s) => s.problem && !s.waiting)?.problem ?? '';
  }

  /** What a script would receive with the choices on show. */
  readonly forScripts = computed(() => this.review()?.cases[this.trials().findIndex((t) => t.id === this.trial().id)]?.inputs);

  uses(name: string) {
    return this.review()?.uses.filter((u) => u.name === name) ?? [];
  }

  /** Shows a step, and points out a part of it. */
  show(spot: Spot): void {
    this.flow.selectedId.set(spot.step);
    this.spot.set({ ...spot });
  }
}
