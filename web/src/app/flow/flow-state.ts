// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, Injectable, signal } from '@angular/core';
import { Definition, DocumentTemplate, PdfBlock, PdfLayout, StepSpec, StepType } from '../core/models';
import { freeName, History } from '../designer/history';
import { inRunOrder, needs } from './flow-layout';
import { givesRows, kindOf, renameInLayout, renameRead } from './step-types';

const NAME = /^[A-Za-z]\w{0,39}$/;

/** The steps being edited. */
@Injectable()
export class FlowState extends History {
  readonly selectedId = signal<string | null>(null);
  readonly steps = computed(() => this.definition()?.steps ?? []);
  readonly selected = computed(() => this.steps().find((s) => s.id === this.selectedId()));

  open(definition: Definition): void {
    this.begin(definition, true);
    if (!this.selected()) {
      this.selectedId.set(definition.steps[0]?.id ?? null);
    }
  }

  change(edit: (draft: Definition) => void, key: string | null = null): void {
    const current = this.definition();
    if (current) {
      const draft = structuredClone(current);
      edit(draft);
      this.record(draft, key);
    }
  }

  update(id: string, edit: (step: StepSpec) => void, key: string | null = null): void {
    this.change((d) => d.steps.filter((s) => s.id === id).forEach(edit), key);
  }

  /** Adds a step. A new script or document starts by reading the selected step's result, which is nearly always why it was added. */
  add(type: StepType): void {
    const id = freeName(kindOf(type).name, this.steps().map((s) => s.id));
    const selected = this.selected();
    const from = (type === 'SCRIPT' || type === 'DOCUMENT') && selected && givesRows(selected) ? selected.id : undefined;
    this.change((d) => {
      d.steps.push({ id, name: null, type, connection: null, code: type === 'DOCUMENT' ? 'Report' : '', format: type === 'STORAGE' ? 'CSV' : null, dependsOn: from ? [from] : [] });
      d.steps = inRunOrder(d.steps);
    });
    this.selectedId.set(id);
  }

  remove(id: string): void {
    this.change((d) => {
      d.steps = d.steps.filter((s) => s.id !== id);
      d.steps.forEach((s) => (s.dependsOn = s.dependsOn.filter((other) => other !== id)));
    });
    this.selectedId.set(this.steps()[0]?.id ?? null);
  }

  /** Sets the file that a document is made from, and links the step to those that the file reads. */
  setTemplate(id: string, template: DocumentTemplate, names: string[]): void {
    this.change((d) => {
      const linked = names.filter((name) => this.canConnect(name, id));
      d.steps.filter((s) => s.id === id).forEach((s) => {
        s.template = template;
        delete s.layout;
        s.dependsOn = [...s.dependsOn, ...linked];
      });
      d.steps = inRunOrder(d.steps);
    });
  }

  /** Makes a document a PDF with this layout, or lets go of the layout if there is none. */
  setLayout(id: string, layout: PdfLayout | null): void {
    this.update(id, (s) => {
      delete s.template;
      if (layout) {
        s.layout = layout;
      } else {
        delete s.layout;
      }
    });
  }

  /** Shows the rows of a step in one part of a PDF, and links the document to that step. The part keeps its title. */
  showInLayout(id: string, index: number, source: string, block: PdfBlock): void {
    const link = this.canConnect(source, id);
    this.change((d) => {
      d.steps.filter((s) => s.id === id).forEach((s) => {
        const before = s.layout?.blocks[index];
        if (before) {
          Object.assign(before, block, { text: before.text });
          s.dependsOn = link ? [...s.dependsOn, source] : s.dependsOn;
        }
      });
      d.steps = inRunOrder(d.steps);
    });
  }

  /** A link must not repeat another or make steps wait for each other, and a document has nothing to pass on. */
  canConnect(from: string, to: string): boolean {
    const source = this.steps().find((s) => s.id === from);
    return !!source && givesRows(source) && from !== to && !this.steps().find((s) => s.id === to)?.dependsOn.includes(from) && !needs(this.steps(), from, to);
  }

  connect(from: string, to: string): void {
    if (this.canConnect(from, to)) {
      this.link(to, (earlier) => [...earlier, from]);
    }
  }

  disconnect(from: string, to: string): void {
    this.link(to, (earlier) => earlier.filter((id) => id !== from));
  }

  private link(to: string, edit: (earlier: string[]) => string[]): void {
    this.change((d) => {
      d.steps.filter((s) => s.id === to).forEach((s) => (s.dependsOn = edit(s.dependsOn)));
      d.steps = inRunOrder(d.steps);
    });
  }

  /** Renames a step in links, on the page and where later steps read its result. False if the name cannot be used. */
  rename(id: string, to: string): boolean {
    if (id === to) {
      return true;
    }
    if (!NAME.test(to) || this.steps().some((s) => s.id === to)) {
      return false;
    }
    this.change((d) => {
      for (const step of d.steps) {
        if (step.dependsOn.includes(id)) {
          step.code = renameRead(step, id, to);
          renameInLayout(step.layout, id, to);
        }
        step.id = step.id === id ? to : step.id;
        step.dependsOn = step.dependsOn.map((other) => (other === id ? to : other));
      }
      d.page?.widgets.filter((w) => w.step === id).forEach((w) => (w.step = to));
      d.limits?.filter((l) => l.step === id).forEach((l) => (l.step = to));
    });
    this.selectedId.set(to);
    return true;
  }
}
