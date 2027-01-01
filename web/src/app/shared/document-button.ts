// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, inject, input, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Api, errorText } from '../core/api';
import { download } from './download';

/** Saves the document that a step made. */
@Component({
  selector: 'app-document-button',
  imports: [MatButton],
  template: `
    <button mat-stroked-button type="button" [disabled]="!ready() || saving()" (click)="save()">{{ label() }}</button>
    @if (problem()) { <span class="error" role="alert">{{ problem() }}</span> }
  `,
  styles: `:host { display: inline-flex; gap: 8px; align-items: center; flex-wrap: wrap; }`,
})
export class DocumentButton {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  readonly label = input('Download');
  readonly ready = input(true);
  protected readonly saving = signal(false);
  protected readonly problem = signal('');

  protected async save(): Promise<void> {
    this.saving.set(true);
    this.problem.set('');
    try {
      const { name, data } = await this.api.document(this.runId(), this.stepId());
      download(name, data);
    } catch (e) {
      this.problem.set(errorText(e));
    } finally {
      this.saving.set(false);
    }
  }
}
