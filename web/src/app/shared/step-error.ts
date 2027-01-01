// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, input } from '@angular/core';
import { StepStatus } from '../core/models';

/** Why a step failed. Tool Admins also see the technical reason. */
@Component({
  selector: 'app-step-error',
  template: `
    <div class="error" role="alert">{{ step().error }}</div>
    @if (step().errorDetail) { <div class="detail"><span class="muted">Only Tool Admins see this:</span> {{ step().errorDetail }}</div> }
  `,
  styles: ':host { display: block; } .detail { margin-top: 4px; white-space: pre-wrap; overflow-wrap: anywhere; }',
})
export class StepError {
  readonly step = input.required<StepStatus>();
}
