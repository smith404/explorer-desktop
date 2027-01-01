// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { JsonPipe } from '@angular/common';
import { Component, computed, inject, input, resource } from '@angular/core';
import { Api, errorText } from '../core/api';
import { InputValues, RunDetail, StepSpec } from '../core/models';
import { FlowState } from './flow-state';

const TYPING_MS = 400;

/** Shows the query that the choices on the page would make, as either is changed. */
@Component({
  selector: 'app-query-preview',
  imports: [JsonPipe],
  template: `
    <p class="muted">The query with the choices made on the test tab. Values are sent separately from the query, so nothing entered can change what it does.</p>
    @if (shown(); as result) {
      @if (result.problem) { <p class="error">{{ result.problem }}</p> } @else { <pre class="code" tabindex="0" aria-label="Query preview">{{ result.query }}</pre> }
    }
    <details><summary>Configuration: the choices as JSON</summary><pre class="code">{{ configuration() | json }}</pre></details>
  `,
  styles: `p { margin: 4px 0; } summary { cursor: pointer; } `,
})
export class QueryPreview {
  private readonly api = inject(Api);
  private readonly flow = inject(FlowState);
  readonly step = input.required<StepSpec>();
  readonly configuration = input.required<InputValues>();
  /** Supplies the results of earlier steps. */
  readonly run = input<RunDetail | undefined>(undefined);
  private readonly finished = computed(() => (this.run()?.steps.some((s) => s.status === 'SUCCEEDED') ? (this.run()?.run.id ?? null) : null));

  private readonly preview = resource({
    params: () => {
      const definition = this.flow.definition();
      return definition && this.step().code.trim()
        ? { definition, stepId: this.step().id, inputs: this.configuration(), runId: this.finished(), status: this.run()?.run.status } : undefined;
    },
    loader: async ({ params: { definition, stepId, inputs, runId }, abortSignal }) => {
      await new Promise((done) => setTimeout(done, TYPING_MS));
      if (abortSignal.aborted) {
        return undefined;
      }
      try {
        return await this.api.previewQuery(definition, stepId, inputs, runId);
      } catch (e) {
        return { query: null, problem: errorText(e) };
      }
    },
  });
  protected readonly shown = computed(() => (this.preview.hasValue() ? this.preview.value() : undefined));
}
