// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DecimalPipe } from '@angular/common';
import { Component, computed, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { RunDetail, StepSpec, Widget } from '../core/models';
import { DragState } from '../designer/drag';
import { Status } from '../shared/status';
import { arrange, Around, BOX, curve, Point, SIDE } from './flow-layout';
import { FlowState } from './flow-state';
import { givesRows, kindOf, missing, STEP_KINDS } from './step-types';

/** A picture of the steps and how they are linked. Steps arrange themselves; dragging from one to another links them. */
@Component({
  selector: 'app-step-flow',
  imports: [DecimalPipe, MatButton, Status],
  providers: [DragState],
  host: { '[class.tall]': '!!around()' },
  template: `
    @if (!readOnly()) {
      <div class="row add" data-tour-id="add-step"><span>Add</span>
        @for (kind of kinds(); track kind.type) { <button mat-stroked-button type="button" (click)="flow.add(kind.type)">{{ kind.label }}</button> }
        <span class="spacer"></span>
        @if (!around()) {
          <button mat-button type="button" [disabled]="!flow.canUndo()" (click)="flow.undo()">Undo</button>
          <button mat-button type="button" [disabled]="!flow.canRedo()" (click)="flow.redo()">Redo</button>
        }
      </div>
    }
    <div class="flow" data-tour-id="step-flow">
      @if (picture().boxes.length || picture().fields.length) {
        <div #area class="area" [style.width.px]="picture().width" [style.height.px]="picture().height">
          <svg aria-hidden="true" [attr.width]="picture().width" [attr.height]="picture().height">
            <defs><marker id="flow-arrow" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="10" markerHeight="10" markerUnits="userSpaceOnUse" orient="auto"><path d="M0 0L8 4L0 8Z" /></marker></defs>
            @for (line of picture().lines; track line.from + '>' + line.to) {
              <path class="line" [class.order]="!line.data" [class.near]="line.from === current() || line.to === current()" [attr.d]="line.path" marker-end="url(#flow-arrow)" />
            }
            @if (pending(); as p) { <path class="line near" [attr.d]="p.path" marker-end="url(#flow-arrow)" /> }
          </svg>
          @if (!readOnly()) {
            @for (line of links(); track line.from + '>' + line.to) {
              <button type="button" class="cut" [style.left.px]="line.middle.x" [style.top.px]="line.middle.y"
                [attr.aria-label]="'Remove the link from ' + line.from + ' to ' + line.to" title="Remove this link" (click)="flow.disconnect(line.from, line.to)">×</button>
            }
          }
          @for (box of picture().fields; track box.key) {
            <div class="step side field" [attr.data-step]="box.key" [style.left.px]="box.x" [style.top.px]="box.y" [style.width.px]="side.width" [style.height.px]="side.height"
              [class.selected]="box.key === current()" [class.barred]="barred(box.key)">
              <button type="button" class="face" [attr.aria-current]="box.key === current()" (click)="picked.emit(box.key)"><span class="kind">Input: {{ box.input.label || box.input.name }}</span><code>{{ box.input.name }}</code></button>
              @if (!readOnly()) { <span class="port" aria-hidden="true" title="Drag to the step that should use it" (pointerdown)="drag($event, box.key)"></span> }
            </div>
          }
          @for (box of picture().shown; track box.key) {
            <div class="step side shown" [attr.data-step]="box.key" [style.left.px]="box.x" [style.top.px]="box.y" [style.width.px]="side.width" [style.height.px]="side.height"
              [class.selected]="box.key === current()" [class.target]="pending()?.over === box.key" [class.barred]="barred(box.key)">
              <button type="button" class="face" [attr.aria-current]="box.key === current()" (click)="picked.emit(box.key)"><span class="kind">Output: {{ shownAs[box.widget.type] }}</span><span>{{ box.widget.title || box.widget.id }}</span></button>
            </div>
          }
          @for (box of picture().boxes; track box.step.id) {
            <div class="step" [attr.data-step]="box.step.id" [style.left.px]="box.x" [style.top.px]="box.y" [style.width.px]="size.width" [style.height.px]="size.height"
              [class.selected]="box.step.id === current()" [class.target]="pending()?.over === box.step.id" [class.barred]="barred(box.step.id)">
              <button type="button" class="face" [attr.aria-current]="box.step.id === current()" (click)="flow.selectedId.set(box.step.id); picked.emit(box.step.id)" (keydown.delete)="remove(box.step.id)">
                <span class="kind">{{ kindOf(box.step.type).label }}</span>
                <strong>{{ box.step.id }}</strong>
                @if (missing(box.step); as gap) { <span class="error">{{ gap }}</span> }
                @else if (result(box.step.id); as r) {
                  <span class="result"><app-status [value]="r.status" />@if (r.waiting) { its data source is busy } @if (r.rowCount !== null && givesRows(box.step)) { {{ r.rowCount | number }} rows }</span>
                } @else { <span class="muted">{{ about(box.step) }}</span> }
              </button>
              @if (!readOnly() && (around() || givesRows(box.step))) { <span class="port" aria-hidden="true" title="Drag to the step that should come next" (pointerdown)="drag($event, box.step.id)"></span> }
            </div>
          }
        </div>
      } @else { <p class="muted">{{ readOnly() ? 'There are no steps.' : 'Add a step to start. Each one fetches or calculates a table of data.' }}</p> }
    </div>
    @if (around()) {
      <p class="muted key">Input is on the left in blue, steps are in the middle, and output is on the right in green.@if (!readOnly()) { Drag from a dot to connect things. } Steps that are not linked run at the same time.</p>
    } @else if (picture().boxes.length > 1) {
      <p class="muted key">@if (!readOnly()) { Drag from the dot on a step to the step that comes next. } A solid line passes on a result. A dashed line only sets the order. Steps that are not linked run at the same time.</p>
    }
  `,
  styles: `
    .add { gap: 8px; margin-bottom: 8px; }
    .flow { overflow: auto; max-height: 300px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; background: var(--mat-sys-surface-container-lowest); }
    .flow > p { padding: 32px; text-align: center; }
    .key { font: var(--mat-sys-body-small); margin: 6px 0 2px; }
    .area { position: relative; margin: 0 auto; }
    svg { position: absolute; inset: 0; pointer-events: none; overflow: visible; }
    .line { fill: none; stroke: var(--mat-sys-outline); stroke-width: 1.5; }
    .order { stroke-dasharray: 5 4; }
    .near { stroke: var(--mat-sys-primary); stroke-width: 2; }
    marker path { fill: var(--mat-sys-outline); }
    .step { position: absolute; box-sizing: border-box; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; }
    .selected { outline: 2px solid var(--mat-sys-primary); }
    .target { background: var(--mat-sys-secondary-container); }
    :host(.tall) { display: flex; flex-direction: column; min-height: 0; height: 100%; } :host(.tall) .flow { flex: 1; min-height: 0; max-height: none; }
    .side .face { padding: 4px 16px 4px 12px; gap: 0; font: var(--mat-sys-body-small); } .side code { font-size: 13px; }
    .field { border-left: 4px solid var(--input-side); } .shown { border-right: 4px solid var(--output-side); }
    .barred { opacity: 0.4; }
    .face { all: unset; box-sizing: border-box; width: 100%; height: 100%; padding: 8px 16px 8px 12px; display: flex; flex-direction: column; gap: 2px; cursor: pointer; border-radius: 8px; }
    .face:focus-visible { outline: 2px solid var(--mat-sys-primary); outline-offset: 2px; }
    .face > * { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .kind { font: var(--mat-sys-label-small); color: var(--mat-sys-on-surface-variant); }
    .result { font: var(--mat-sys-body-small); }
    .port { position: absolute; right: -10px; top: calc(50% - 10px); width: 20px; height: 20px; cursor: crosshair; touch-action: none; }
    .port::after { content: ''; position: absolute; inset: 4px; border-radius: 50%; background: var(--mat-sys-primary); border: 2px solid var(--mat-sys-surface-container-lowest); box-sizing: border-box; }
    .port:hover::after { inset: 1px; }
    .cut { all: unset; position: absolute; width: 18px; height: 18px; margin: -9px 0 0 -9px; text-align: center; font: 14px/18px sans-serif; border-radius: 50%; cursor: pointer; opacity: 0.35; background: var(--mat-sys-surface-container-high); }
    .cut:hover, .cut:focus-visible { opacity: 1; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); outline: 1px solid var(--mat-sys-error); }
  `,
})
export class StepFlow {
  protected readonly flow = inject(FlowState);
  private readonly pointer = inject(DragState);
  readonly readOnly = input(false);
  /** The latest test, which shows how each step went. */
  readonly run = input<RunDetail | undefined>(undefined);
  /** The page around the steps. Without it, only the steps are shown. */
  readonly around = input<Around | undefined>(undefined);
  /** What is selected, if it is not a step. */
  readonly item = input<string | null>(null);
  /** The key of something that was chosen. */
  readonly picked = output<string>();
  /** Something was dragged to something else, and at least one of them is not a step. */
  readonly joined = output<{ from: string; to: string }>();
  protected readonly current = computed(() => this.item() ?? this.flow.selectedId());
  protected readonly shownAs: Partial<Record<Widget['type'], string>> = { CHART: 'chart', GRID: 'grid', FIGURE: 'figure', DOWNLOAD: 'download' };
  protected readonly side = SIDE;
  private readonly area = viewChild<ElementRef<HTMLElement>>('area');
  protected readonly picture = computed(() => arrange(this.flow.steps(), this.around()));
  protected readonly links = computed(() => this.picture().lines.filter((l) => l.link));
  protected readonly pending = signal<{ from: string; over: string | null; path: string } | undefined>(undefined);
  /** The values of a list cannot come from a document. */
  protected readonly kinds = computed(() => STEP_KINDS.filter((k) => k.type !== 'DOCUMENT' || !this.flow.definition()?.list));
  protected readonly givesRows = givesRows;
  protected readonly kindOf = kindOf;
  protected readonly missing = missing;
  protected readonly size = BOX;

  protected result(id: string) {
    return this.run()?.steps.find((s) => s.stepId === id);
  }

  protected about(step: StepSpec): string {
    return step.connection ?? (step.type === 'LIST' ? step.code : (step.layout ? 'PDF' : (step.template?.name ?? '')));
  }

  /** While a link is being drawn, steps it cannot go to are faded. */
  protected barred(id: string): boolean {
    const from = this.pending()?.from;
    return !!from && from !== id && !this.canJoin(from, id);
  }

  /** A field goes to a step that can use choices, and a result to something on the page that can show it. */
  private canJoin(from: string, to: string): boolean {
    const { fields, shown } = this.picture();
    if (fields.some((f) => f.key === from)) {
      return this.flow.steps().some((s) => s.id === to && s.type !== 'LIST');
    }
    const target = shown.find((s) => s.key === to)?.widget;
    return target ? this.flow.steps().some((s) => s.id === from && givesRows(s) !== (target.type === 'DOWNLOAD')) : this.flow.canConnect(from, to);
  }

  protected remove(id: string): void {
    if (!this.readOnly()) {
      this.flow.remove(id);
    }
  }

  protected drag(event: PointerEvent, from: string): void {
    const step = this.picture().boxes.find((b) => b.step.id === from);
    const box = step ?? this.picture().fields.find((f) => f.key === from);
    if (event.button !== 0 || !box) {
      return;
    }
    event.preventDefault();
    const start: Point = { x: box.x + BOX.width, y: box.y + (step ? BOX : SIDE).height / 2 };
    this.pointer.follow(event, (e) => {
      const corner = this.area()?.nativeElement.getBoundingClientRect();
      const end = { x: e.clientX - (corner?.left ?? 0), y: e.clientY - (corner?.top ?? 0) };
      const under = document.elementsFromPoint(e.clientX, e.clientY).map((el) => el.closest<HTMLElement>('[data-step]')?.dataset['step']).find((id) => id);
      this.pending.set({ from, over: under && this.canJoin(from, under) ? under : null, path: `M ${start.x} ${start.y} ${curve(start, end)}` });
    }, (finished) => {
      const over = this.pending()?.over;
      this.pending.set(undefined);
      if (finished && over && [from, over].every((key) => this.flow.steps().some((s) => s.id === key))) {
        this.flow.connect(from, over);
        this.flow.selectedId.set(over);
        this.picked.emit(over);
      } else if (finished && over) {
        this.joined.emit({ from, to: over });
      }
    });
  }
}
