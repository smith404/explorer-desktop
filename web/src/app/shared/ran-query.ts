// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, linkedSignal, resource } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api, errorText } from '../core/api';

/** Shows admins exactly what a step asked its data source for. */
@Component({
  selector: 'app-ran-query',
  imports: [MatButton],
  template: `
    <button mat-button type="button" [attr.aria-expanded]="open()" (click)="open.set(!open())">{{ open() ? 'Hide the query that ran' : 'Show the query that ran' }}</button>
    @if (open()) {
      @if (query.error(); as error) { <p class="error" role="alert">{{ describe(error) }}</p> }
      @else if (query.hasValue()) { <pre class="code" tabindex="0" aria-label="Query that ran">{{ query.value().query || 'This step did not send a query.' }}</pre> }
    }
  `,
})
export class RanQuery {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  protected readonly open = linkedSignal({ source: () => `${this.runId()}/${this.stepId()}`, computation: () => false });
  protected readonly query = resource({
    params: () => (this.open() ? { run: this.runId(), step: this.stepId() } : undefined),
    loader: ({ params }) => this.api.ranQuery(params.run, params.step),
  });
  protected readonly describe = errorText;
}
