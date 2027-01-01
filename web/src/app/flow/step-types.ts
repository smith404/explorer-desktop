// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DataSourceType, PdfLayout, StepSpec, StepType } from '../core/models';

export interface StepKind {
  type: StepType;
  label: string;
  /** Start of the name given to a new step. */
  name: string;
  source: DataSourceType | null;
  hint: string;
  /** How a query or script refers to an input. */
  reference: (input: string) => string;
}

const QUERY_HINT = 'Use {{ name }} for a choice, {{ step.column }} for an earlier result, and {% if name %} … {% endif %} for parts that depend on a choice. Leave out quotes';

export const STEP_KINDS: StepKind[] = [
  { type: 'SQL', label: 'SQL query', name: 'query', source: 'SQLSERVER', reference: (i) => `{{ ${i} }}`, hint: QUERY_HINT },
  { type: 'DAX', label: 'DAX query', name: 'dax', source: 'ANALYSIS_SERVICES', reference: (i) => `{{ ${i} }}`, hint: QUERY_HINT },
  { type: 'STORAGE', label: 'Storage file', name: 'file', source: 'STORAGE', reference: (i) => `{{ ${i} }}`, hint: 'File path. Use {{ name }} for a choice' },
  { type: 'SCRIPT', label: 'Groovy script', name: 'calculation', source: null, reference: (i) => `inputs.${i}`,
    hint: "Read with eachRow('step') { row -> }, write with emit(column: value). Inputs are in inputs.name" },
  { type: 'LIST', label: 'Shared list', name: 'list', source: null, reference: (i) => i, hint: 'Gives later steps the columns position, value, label and group' },
  { type: 'DOCUMENT', label: 'Document', name: 'document', source: null, reference: (i) => `{{ ${i} }}`, hint: 'Makes a Word, Excel or PDF file for people to download' },
];

export const kindOf = (type: StepType): StepKind => STEP_KINDS.find((k) => k.type === type) ?? (STEP_KINDS[0] as StepKind);

/** What a step still needs before it can run. */
export function missing(step: StepSpec): string {
  if (kindOf(step.type).source && !step.connection) {
    return 'Needs a data source';
  }
  if (step.type === 'DOCUMENT' && !step.template && !step.layout) {
    return 'Needs a template or layout';
  }
  return step.code.trim() ? '' : { SQL: 'Needs a query', DAX: 'Needs a query', STORAGE: 'Needs a path', SCRIPT: 'Needs a script', LIST: 'Needs a list', DOCUMENT: 'Needs a name' }[step.type];
}

/** A document is the end of the line: it has no rows for other steps, grids or charts. */
export const givesRows = (step: Pick<StepSpec, 'type'>): boolean => step.type !== 'DOCUMENT';

export const isQuery = (step: StepSpec): boolean => step.type === 'SQL' || step.type === 'DAX';

/** True if a step's text is a template with tags. */
const hasTags = (step: StepSpec): boolean => step.type !== 'SCRIPT' && step.type !== 'LIST';

/** Edits only what is inside template tags. */
function editTags(code: string, edit: (inside: string) => string): string {
  let inside = false;
  return code.split(/(\{\{|\{%|\}\}|%\})/).map((part) => {
    if (part === '{{' || part === '{%') {
      inside = true;
    } else if (part === '}}' || part === '%}') {
      inside = false;
    } else if (inside) {
      return edit(part);
    }
    return part;
  }).join('');
}

/** A name on its own: not part of a longer word, a column of something else, or quoted text. */
const named = (name: string): RegExp => new RegExp(String.raw`(?<![.\w'"])${name}\b`, 'g');

/** True if a step uses the rows of another one, rather than only waiting for it. */
export function reads(step: StepSpec, id: string): boolean {
  return step.type === 'SCRIPT' || step.type === 'DOCUMENT' || (hasTags(step) && editTags(step.code, (inside) => inside.replace(named(id), `${id}!`)) !== step.code);
}

/** Changes the name of an earlier step wherever this one's code reads it. */
export function renameRead(step: StepSpec, id: string, to: string): string {
  if (step.type === 'SCRIPT') {
    return step.code.replace(new RegExp(String.raw`\b(rows|eachRow)(\s*\(\s*)(['"])${id}\3`, 'g'), `$1$2$3${to}$3`);
  }
  return hasTags(step) ? editTags(step.code, (inside) => inside.replace(named(id), to)) : step.code;
}

/** Changes the name of a choice wherever a step uses it. */
export function renameChoice(step: StepSpec, name: string, to: string): string {
  if (step.type === 'SCRIPT') {
    return step.code.replace(new RegExp(String.raw`\b(inputs\??\.)${name}\b`, 'g'), `$1${to}`).replace(new RegExp(String.raw`\b(inputs\[\s*(['"]))${name}\2`, 'g'), `$1${to}$2`);
  }
  return renameRead(step, name, to);
}

/** True if a tag, or another way to read a choice, is about this name. */
export const mentions = (text: string, name: string): boolean => new RegExp(String.raw`(?<![\w'"])${name}\b`).test(text);

/** Changes the name of a step or choice wherever a PDF shows it. */
export function renameInLayout(layout: PdfLayout | null | undefined, id: string, to: string): void {
  if (!layout) {
    return;
  }
  const edited = (text: string): string => editTags(text, (inside) => inside.replace(named(id), to));
  layout.header = layout.header && edited(layout.header);
  layout.footer = layout.footer && edited(layout.footer);
  for (const block of layout.blocks) {
    block.text = block.text && edited(block.text);
    block.step = block.step === id ? to : block.step;
    block.figures.forEach((f) => {
      f.label = edited(f.label);
      f.text = edited(f.text);
    });
  }
}
