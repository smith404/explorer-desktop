// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, ElementRef, input, output, signal, viewChild } from '@angular/core';
import { StepType } from '../core/models';
import { mentions } from '../flow/step-types';
import { complete, Completion, Usable } from './completion';

const TAGS = String.raw`\{\{[\s\S]*?\}\}|\{%[\s\S]*?%\}`;
/** How each kind of step writes the choices it uses. */
const WRITTEN: Record<StepType, string> = {
  SQL: TAGS, DAX: TAGS, STORAGE: TAGS, DOCUMENT: TAGS, SCRIPT: String.raw`\binputs\??\.\w+|\binputs\[\s*['"]\w+['"]\s*\]`, LIST: '$^',
};
const COMMENT = String.raw`--[^\n]*|//[^\n]*|/\*[\s\S]*?\*/`;
const SCRIPT_COMMENT = String.raw`//[^\n]*|/\*[\s\S]*?\*/`;
const TEXT = String.raw`'[^'{\n]*'|"[^"{\n]*"`;
const WORDS = {
  SQL: new Set(('SELECT FROM WHERE AND OR NOT IN IS NULL AS ON JOIN LEFT RIGHT INNER OUTER FULL CROSS APPLY GROUP ORDER BY HAVING TOP DISTINCT UNION ALL CASE WHEN THEN ELSE END LIKE BETWEEN EXISTS ASC DESC WITH OVER PARTITION OPTION '
    + 'SUM COUNT AVG MIN MAX COALESCE CAST CONVERT').split(' ')),
  DAX: new Set(('EVALUATE DEFINE VAR RETURN MEASURE ORDER BY ASC DESC IN NOT TRUE FALSE BLANK FILTER ALL VALUES CALCULATE CALCULATETABLE SUMMARIZECOLUMNS ADDCOLUMNS SELECTCOLUMNS KEEPFILTERS TREATAS SUM SUMX DIVIDE TOPN ROW').split(' ')),
  SCRIPT: new Set('def if else for while return in new true false null as import switch case break continue rows eachRow emit'.split(' ')),
};

interface Part {
  text: string;
  kind: string;
  mine: boolean;
}

/** The text of a step, with line numbers, colours and suggestions. The places that use choices stand out, and those of the selected field most of all. */
@Component({
  selector: 'app-code-box',
  template: `
    <div #back class="back" aria-hidden="true">@for (line of lines(); track $index) {<div class="line" [class.fault]="faults().includes($index + 1)">@for (part of line; track $index) {<span [class]="part.kind" [class.mine]="part.mine">{{ part.text }}</span>}@if (!line.length) {<br />}</div>}</div>
    <textarea #area [value]="code()" [readonly]="readOnly()" [attr.aria-label]="label()" [placeholder]="hint()" spellcheck="false" autocomplete="off" aria-autocomplete="list" aria-haspopup="listbox"
      [attr.aria-controls]="offer() ? 'code-options' : null" [attr.aria-activedescendant]="offer() ? 'code-option-' + active() : null"
      (input)="typed()" (scroll)="follow()" (click)="offer.set(null); pick()" (blur)="offer.set(null)" (keydown)="key($event)"></textarea>
    @if (offer(); as o) {
      <ul id="code-options" role="listbox" aria-label="Suggestions" [style.left.px]="place().x" [style.top.px]="place().y">
        @for (option of o.options; track option.text + option.note) {
          <li role="option" [id]="'code-option-' + $index" [attr.aria-selected]="$index === active()" (mousedown)="$event.preventDefault(); accept($index)"><code>{{ option.text }}</code><span class="muted">{{ option.note }}</span></li>
        }
      </ul>
    }
  `,
  styles: `
    :host { display: block; position: relative; min-height: 0; border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; background: var(--mat-sys-surface-container-lowest); overflow: hidden; }
    :host(:focus-within) { outline: 2px solid var(--mat-sys-primary); }
    .back, textarea { box-sizing: border-box; margin: 0; padding: 8px 10px 8px 44px; border: 0; font: 13px/20px Consolas, 'Cascadia Mono', monospace; letter-spacing: 0; tab-size: 4; white-space: pre-wrap; overflow-wrap: break-word; }
    .back { position: absolute; inset: 0; overflow-y: scroll; scrollbar-color: transparent transparent; pointer-events: none; counter-reset: line; }
    .line { position: relative; counter-increment: line; }
    .line::before { content: counter(line); position: absolute; left: -44px; width: 32px; text-align: right; color: var(--mat-sys-on-surface-variant); opacity: 0.7; }
    .fault::before { color: var(--mat-sys-surface-container-lowest); background: var(--mat-sys-error); opacity: 1; padding-right: 2px; left: -42px; }
    textarea { position: relative; display: block; width: 100%; height: 100%; overflow-y: scroll; resize: none; outline: 0; background: transparent; color: transparent; caret-color: var(--mat-sys-on-surface); }
    textarea::placeholder { color: var(--mat-sys-on-surface-variant); }
    .tag { border-radius: 3px; background: color-mix(in srgb, var(--mat-sys-primary) 14%, transparent); }
    .mine { background: color-mix(in srgb, #f9ab00 45%, transparent); }
    .word { color: light-dark(#0b57d0, #a8c7fa); } .text { color: light-dark(#a5300f, #f6aea9); } .comment { color: light-dark(#4d6b4f, #9dc3a0); font-style: italic; } .number { color: light-dark(#7b1fa2, #d7aefb); }
    ul { position: fixed; z-index: 10; margin: 0; padding: 4px; max-height: 220px; min-width: 220px; overflow: auto; list-style: none; border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; background: var(--mat-sys-surface-container-lowest); box-shadow: 0 4px 12px rgb(0 0 0 / 25%); }
    li { display: flex; justify-content: space-between; gap: 24px; padding: 4px 8px; border-radius: 4px; font-size: 13px; cursor: pointer; } li[aria-selected='true'] { background: var(--mat-sys-secondary-container); }
  `,
})
export class CodeBox {
  readonly code = input.required<string>();
  readonly type = input.required<StepType>();
  /** The choice whose tags stand out. */
  readonly name = input<string | null>(null);
  /** What to suggest. */
  readonly usable = input<Usable>({ inputs: [], earlier: [] });
  /** Numbers of lines with a problem. */
  readonly faults = input<number[]>([]);
  readonly label = input('Text of the step');
  readonly hint = input('');
  readonly readOnly = input(false);
  readonly changed = output<string>();
  /** The text of a tag that was clicked. */
  readonly picked = output<string>();
  private readonly area = viewChild.required<ElementRef<HTMLTextAreaElement>>('area');
  private readonly back = viewChild.required<ElementRef<HTMLElement>>('back');
  protected readonly offer = signal<Completion | null>(null);
  protected readonly active = signal(0);
  protected readonly place = signal({ x: 0, y: 0 });

  private readonly parts = computed(() => split(this.code(), this.type()).map((part): Part => ({ ...part, mine: part.kind === 'tag' && !!this.name() && mentions(part.text, this.name() ?? '') })));
  protected readonly lines = computed(() => {
    const lines: Part[][] = [[]];
    for (const part of this.parts()) {
      part.text.split('\n').forEach((text, i) => {
        if (i) {
          lines.push([]);
        }
        if (text) {
          lines.at(-1)?.push({ ...part, text });
        }
      });
    }
    return lines;
  });

  /** Where the cursor is, or the end if nobody has been here. */
  cursor(): number {
    const area = this.area().nativeElement;
    return area.selectionStart || area.value.length;
  }

  /** Selects a part, and brings it into view. */
  select(from: number, to: number): void {
    const area = this.area().nativeElement;
    area.focus({ preventScroll: true });
    area.setSelectionRange(from, to);
    const line = this.back().nativeElement.children[area.value.slice(0, from).split('\n').length - 1] as HTMLElement | undefined;
    area.scrollTop = Math.max(0, (line?.offsetTop ?? 0) - area.clientHeight / 2);
    this.follow();
  }

  selectLine(line: number): void {
    const lines = this.area().nativeElement.value.split('\n');
    const from = lines.slice(0, line - 1).reduce((sum, text) => sum + text.length + 1, 0);
    this.select(from, from + (lines[line - 1]?.length ?? 0));
  }

  /** Puts text where the cursor is. */
  insert(text: string): void {
    const area = this.area().nativeElement;
    const at = this.cursor();
    this.replace(at, Math.max(at, area.selectionEnd), text);
  }

  protected follow(): void {
    this.back().nativeElement.scrollTop = this.area().nativeElement.scrollTop;
    this.offer.set(null);
  }

  protected pick(): void {
    const area = this.area().nativeElement;
    let at = 0;
    for (const part of this.parts()) {
      if (part.kind === 'tag' && area.selectionStart === area.selectionEnd && area.selectionStart > at && area.selectionStart < at + part.text.length) {
        this.picked.emit(part.text);
      }
      at += part.text.length;
    }
  }

  protected typed(): void {
    this.changed.emit(this.area().nativeElement.value);
    this.suggest();
  }

  private suggest(asked = false): void {
    const area = this.area().nativeElement;
    this.active.set(0);
    this.offer.set(this.readOnly() || area.selectionStart !== area.selectionEnd ? null : complete(area.value, area.selectionStart, this.type(), this.usable(), asked));
    const from = this.offer()?.from;
    if (from !== undefined) {
      // The coloured copy behind the text is laid out in the same way, so it tells where the word is.
      setTimeout(() => this.place.set(this.pointAt(from)));
    }
  }

  private pointAt(at: number): { x: number; y: number } {
    const before = this.area().nativeElement.value.slice(0, at).split('\n');
    const line = this.back().nativeElement.children[before.length - 1];
    let left = before.at(-1)?.length ?? 0;
    const range = document.createRange();
    for (const span of line?.children ?? []) {
      const length = span.textContent?.length ?? 0;
      if (span.firstChild && left <= length) {
        range.setStart(span.firstChild, left);
        break;
      }
      left -= length;
    }
    const box = (range.startContainer === document ? line : range)?.getBoundingClientRect?.();
    return { x: box?.left ?? 0, y: (box?.top ?? 0) + 20 };
  }

  protected key(event: KeyboardEvent): void {
    const options = this.offer()?.options.length ?? 0;
    if (event.key === ' ' && event.ctrlKey) {
      event.preventDefault();
      this.suggest(true);
    } else if (options && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
      event.preventDefault();
      this.active.update((i) => (i + (event.key === 'ArrowDown' ? 1 : -1) + options) % options);
    } else if (options && (event.key === 'Enter' || event.key === 'Tab') && !event.ctrlKey) {
      event.preventDefault();
      this.accept(this.active());
    } else if (options && event.key === 'Escape') {
      event.preventDefault();
      this.offer.set(null);
    }
  }

  protected accept(index: number): void {
    const [offer, area] = [this.offer(), this.area().nativeElement];
    const option = offer?.options[index];
    if (offer && option) {
      this.replace(offer.from, area.selectionStart, option.text);
    }
  }

  private replace(from: number, to: number, text: string): void {
    const area = this.area().nativeElement;
    area.setRangeText(text, from, to, 'end');
    area.focus();
    this.offer.set(null);
    this.changed.emit(area.value);
  }
}

/** Cuts text into pieces that each have one colour. */
function split(code: string, type: StepType): Omit<Part, 'mine'>[] {
  if (type === 'STORAGE' || type === 'DOCUMENT') {
    return code.split(new RegExp(`(${WRITTEN[type]})`)).filter(Boolean).map((text) => ({ text, kind: new RegExp(`^(?:${WRITTEN[type]})$`).test(text) ? 'tag' : '' }));
  }
  const words = WORDS[type === 'LIST' ? 'SQL' : type];
  const pieces: Omit<Part, 'mine'>[] = [];
  let at = 0;
  const pattern = new RegExp(`(?<tag>${WRITTEN[type]})|(?<comment>${type === 'SCRIPT' ? SCRIPT_COMMENT : type === 'SQL' ? COMMENT.replace('//[^\\n]*|', '') : COMMENT})|(?<text>${TEXT})|(?<number>\\b\\d+(?:\\.\\d+)?\\b)|(?<word>[A-Za-z_]\\w*)`, 'g');
  for (const match of code.matchAll(pattern)) {
    const kind = Object.entries(match.groups ?? {}).find(([, value]) => value !== undefined)?.[0] ?? '';
    const known = kind !== 'word' || words.has(type === 'SCRIPT' ? match[0] : match[0].toUpperCase());
    if (match.index > at) {
      pieces.push({ text: code.slice(at, match.index), kind: '' });
    }
    pieces.push({ text: match[0], kind: known ? kind : '' });
    at = match.index + match[0].length;
  }
  return at < code.length ? [...pieces, { text: code.slice(at), kind: '' }] : pieces;
}
