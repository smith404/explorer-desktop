// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { InputSpec, StepType } from '../core/models';
import { Earlier } from '../flow/step-columns';

export interface Option {
  text: string;
  note: string;
}

/** What can be written at the cursor, in place of the text from `from` onwards. */
export interface Completion {
  from: number;
  options: Option[];
}

/** What a step can use. */
export interface Usable {
  inputs: InputSpec[];
  earlier: Earlier[];
}

const MOST = 12;
const FILTERS: Option[] = [{ text: 'column', note: 'use the choice as a column name' }, { text: 'table', note: 'use the choice as a table name' }, { text: 'default: 0', note: 'if it is empty' }];
const TEXT_FILTERS: Option[] = [{ text: "format: 'yyyy-MM-dd'", note: 'how a date or number is written' }, { text: 'default: 0', note: 'if it is empty' }];
const TAGS: Option[] = [{ text: 'if', note: 'only when chosen' }, { text: 'unless', note: 'only when not chosen' }, { text: 'for', note: 'repeat a part' }, { text: 'else', note: '' }, { text: 'endif', note: '' }, { text: 'endfor', note: '' }];

/** The letters, digits and underscores that a text ends with. */
function lastWord(text: string): string {
  let start = text.length;
  while (start > 0 && /\w/.test(text.charAt(start - 1))) {
    start--;
  }
  return text.slice(start);
}

/** Suggests names while someone types a query, a script or a path. */
export function complete(code: string, at: number, type: StepType, usable: Usable, asked = false): Completion | null {
  const before = code.slice(0, at);
  const word = lastWord(before);
  const lead = before.slice(0, at - word.length);
  const found = (type === 'SCRIPT' ? inScript(lead, usable, asked || word.length > 1) : inTemplate(lead, type, usable, asked))
    .filter((o) => o.text.toLowerCase().startsWith(word.toLowerCase()) && o.text !== word).slice(0, MOST);
  return found.length ? { from: at - word.length, options: found } : null;
}

const choices = (inputs: InputSpec[], write = (name: string) => name): Option[] => inputs.map((i) => ({ text: write(i.name), note: i.label ?? 'field' }));
const results = (earlier: Earlier[], write = (id: string) => id): Option[] => earlier.map((e) => ({ text: write(e.id), note: 'result of a step' }));
const columns = (earlier: Earlier[]): Option[] => earlier.flatMap((e) => e.names.map((name) => ({ text: name, note: e.id })));

function inScript(lead: string, { inputs, earlier }: Usable, asked: boolean): Option[] {
  if (/\binputs\??\.$/.test(lead)) {
    return choices(inputs);
  }
  if (/\b(?:rows|eachRow)\(['"]$/.test(lead)) {
    return results(earlier);
  }
  if (/\b(?:row|it)\.$/.test(lead)) {
    return [...columns(earlier), ...inputs.flatMap((i) => (i.type === 'TABLE' ? [{ text: 'key', note: i.name }, ...i.columns.map((c) => ({ text: c.name, note: i.name }))] : []))];
  }
  return asked && !/[.'"\w]$/.test(lead)
    ? [...choices(inputs, (n) => `inputs.${n}`), ...results(earlier, (id) => `eachRow('${id}') { row ->  }`), ...results(earlier, (id) => `rows('${id}')`), { text: 'emit(name: value)', note: 'add a row to the result' }] : [];
}

function inTemplate(lead: string, type: StepType, usable: Usable, asked: boolean): Option[] {
  const { inputs, earlier } = usable;
  const names = [...choices(inputs), ...results(earlier)];
  const output = lead.lastIndexOf('{{') > lead.lastIndexOf('}}');
  const tag = lead.lastIndexOf('{%') > lead.lastIndexOf('%}');
  if (!output && !tag) {
    return asked ? [...choices(inputs, (n) => `{{ ${n} }}`), ...results(earlier, (id) => `{{ ${id} }}`)] : [];
  }
  const owner = lead.endsWith('.') ? lastWord(lead.slice(0, -1)) : '';
  if (owner) {
    return columns(earlier.filter((e) => e.id === owner));
  }
  if (/\|\s*$/.test(lead)) {
    return type === 'STORAGE' || type === 'DOCUMENT' ? TEXT_FILTERS : FILTERS;
  }
  return tag && /\{%-?\s*$/.test(lead) ? TAGS : names;
}
