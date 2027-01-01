// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, effect, ElementRef, inject, input, resource, viewChild } from '@angular/core';
import { Api, errorText } from '../core/api';

/** Shows a PDF that a step made, in the browser's own viewer. */
@Component({
  selector: 'app-pdf-preview',
  template: `
    @if (file.error()) { <p class="error" role="alert">{{ describe(file.error()) }}</p> }
    <iframe #frame title="The PDF" [hidden]="!file.hasValue()"></iframe>
  `,
  styles: `iframe { width: 100%; height: 75vh; min-height: 420px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; margin-top: 8px; } iframe[hidden] { display: none; }`,
})
export class PdfPreview {
  private readonly api = inject(Api);
  readonly runId = input.required<string>();
  readonly stepId = input.required<string>();
  private readonly frame = viewChild.required<ElementRef<HTMLIFrameElement>>('frame');
  protected readonly describe = errorText;
  protected readonly file = resource({ params: () => ({ run: this.runId(), step: this.stepId() }), loader: ({ params }) => this.api.document(params.run, params.step) });

  constructor() {
    effect((onCleanup) => {
      if (this.file.hasValue()) {
        const url = URL.createObjectURL(new Blob([this.file.value().data], { type: 'application/pdf' }));
        this.frame().nativeElement.src = url;
        onCleanup(() => URL.revokeObjectURL(url));
      }
    });
  }
}
