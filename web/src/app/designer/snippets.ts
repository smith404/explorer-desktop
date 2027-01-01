// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { InputSpec, StepSpec } from '../core/models';

/** A ready-made way to use a choice in a step. */
export interface Recipe {
  id: string;
  label: string;
  /** Asks which column it is about. */
  column: boolean;
  make: (column: string) => string;
  /** Where it belongs: with the conditions of a query, with its joins, or wherever the cursor is. */
  place: 'filter' | 'join' | 'cursor';
}

/** Text with something added, and where that is. */
export interface Placed {
  code: string;
  from: number;
  to: number;
}

const ORDERED = new Set(['INTEGER', 'DECIMAL', 'DATE']);

/** An empty choice must not leave half a condition behind. */
export const mayBeEmpty = (input: InputSpec): boolean => !input.required && !input.defaultValue;

export function recipes(input: InputSpec, step: StepSpec): Recipe[] {
  switch (step.type) {
    case 'SQL': return sql(input);
    case 'DAX': return dax(input);
    case 'SCRIPT': return script(input);
    case 'STORAGE': return input.multiple || input.type === 'TABLE' ? [] : [value(`{{ ${input.name} }}`, 'Put it in the path of the file')];
    case 'DOCUMENT': return [value(`{{ ${input.name} }}`, 'Put it in the file name')];
    default: return [];
  }
}

const value = (text: string, label = 'Use only its value'): Recipe => ({ id: 'value', label, column: false, place: 'cursor', make: () => text });

function sql(input: InputSpec): Recipe[] {
  const { name } = input;
  const when = (text: string) => (mayBeEmpty(input) ? `{% if ${name} %} AND ${text} {% endif %}` : `AND ${text}`);
  const filter = (id: string, label: string, condition: (column: string) => string): Recipe => ({ id, label, column: true, place: 'filter', make: (column) => when(condition(column)) });
  if (input.type === 'TABLE') {
    const [first] = input.columns;
    return [
      { id: 'join', label: 'Join its rows to a column', column: true, place: 'join', make: (column) => `LEFT JOIN {{ ${name} }} AS ${name} ON ${name}.[key] = ${column}` },
      value(`COALESCE(${name}.[${first?.name ?? 'value'}], 0)`, 'Use a number from joined rows'),
      { id: 'repeat', label: 'Repeat a part for each of its rows', column: false, place: 'cursor', make: () => `{% for row in ${name} %} WHEN {{ row.key }} THEN {{ row.${first?.name ?? 'value'} }} {% endfor %}` },
    ];
  }
  if (input.type === 'BOOLEAN') {
    return [{ id: 'part', label: 'Include a part only for Yes', column: false, place: 'cursor', make: () => `{% if ${name} %} … {% endif %}` }];
  }
  return [
    input.multiple ? filter('in', 'Keep rows that match the choices', (c) => `${c} IN ({{ ${name} }})`)
      : filter('equal', 'Keep rows that match it', (c) => `${c} = {{ ${name} }}`),
    ...(!input.multiple && ORDERED.has(input.type) ? [
      filter('least', 'Keep rows from this value up', (c) => `${c} >= {{ ${name} }}`),
      filter('most', 'Keep rows up to this value', (c) => `${c} <= {{ ${name} }}`),
    ] : []),
    ...(!input.multiple && input.type === 'TEXT' && !input.list ? [filter('contains', 'Keep rows that contain the text', (c) => `${c} LIKE '%' + {{ ${name} }} + '%'`)] : []),
    ...(input.list && !input.multiple && input.type === 'TEXT' ? [value(`{{ ${name} | column }}`, 'Let it choose the column')] : []),
    value(`{{ ${name} }}`),
  ];
}

function dax(input: InputSpec): Recipe[] {
  const { name } = input;
  const when = (text: string) => (mayBeEmpty(input) ? `{% if ${name} %}, ${text}{% endif %}` : `, ${text}`);
  const filter = (id: string, label: string, condition: (column: string) => string): Recipe => ({ id, label, column: true, place: 'cursor', make: (column) => when(condition(column)) });
  if (input.type === 'BOOLEAN') {
    return [{ id: 'part', label: 'Include a part only for Yes', column: false, place: 'cursor', make: () => `{% if ${name} %} … {% endif %}` }];
  }
  if (input.type === 'TABLE') {
    return [value(`{{{ ${name} }}}`, 'Use its rows as a table')];
  }
  return [
    filter('in', 'Filter by what is chosen', (c) => `KEEPFILTERS(TREATAS({{{ ${name} }}}, ${c}))`),
    ...(!input.multiple && ORDERED.has(input.type) ? [
      filter('least', 'Filter from this value up', (c) => `FILTER(ALL(${c}), ${c} >= {{ ${name} }})`),
      filter('most', 'Filter up to this value', (c) => `FILTER(ALL(${c}), ${c} <= {{ ${name} }})`),
    ] : []),
    value(input.multiple ? `{{{ ${name} }}}` : `{{ ${name} }}`),
  ];
}

function script(input: InputSpec): Recipe[] {
  const read = `inputs.${input.name}`;
  if (input.type === 'TABLE') {
    const column = input.columns[0]?.name ?? 'value';
    return [{ id: 'map', label: 'Look up a number for each value', column: false, place: 'cursor', make: () => `def ${input.name} = ${read}.collectEntries { [it.key, it.${column}] }` }, value(read, 'Use its rows')];
  }
  return [
    ...(input.multiple ? [{ id: 'skip', label: 'Skip rows that were not chosen', column: true, place: 'cursor' as const, make: (column: string) => `if (${read} && !(row.${column} in ${read})) { return }` }] : []),
    value(read),
  ];
}

interface Word { text: string; at: number; sure: boolean }

interface Piece { text: string; at: number }

const ENCLOSED = [["'", "'"], ['"', '"'], ['[', ']'], ['--', '\n'], ['/*', '*/'], ['{{', '}}'], ['{%', '%}']] as const;

/** Where something that begins here ends, or null if it does not begin here or never ends. A doubled quote is part of the text. */
function endOfEnclosed(code: string, at: number): number | null {
  const pair = ENCLOSED.find(([open]) => code.startsWith(open, at));
  if (!pair) {
    return null;
  }
  const [open, close] = pair;
  let end = code.indexOf(close, at + open.length);
  while (open === close && end >= 0 && code[end + 1] === close) {
    end = code.indexOf(close, end + 2);
  }
  return end < 0 ? null : end + close.length;
}

/** The words, signs, texts, comments and tags of a query, in order. */
function pieces(code: string): Piece[] {
  const found: Piece[] = [];
  const word = /[A-Za-z_][\w.]*/y;
  for (let at = 0; at < code.length;) {
    word.lastIndex = at;
    const end = endOfEnclosed(code, at) ?? at + (word.exec(code)?.[0].length ?? 1);
    if (code.slice(at, end).trim()) {
      found.push({ text: code.slice(at, end), at });
    }
    at = end;
  }
  return found;
}

/** The main words of a query: outside brackets, text, comments and tags. A word is not sure if it is there only for some choices. */
function mainWords(code: string): Word[] {
  const words: Word[] = [];
  let brackets = 0;
  let branches = 0;
  for (const { text, at } of pieces(code)) {
    if (text.startsWith('{%')) {
      const tag = /\w+/.exec(text)?.[0] ?? '';
      branches += ['if', 'unless', 'for'].includes(tag) ? 1 : tag.startsWith('end') ? -1 : 0;
    } else if (text === '(' || text === ')') {
      brackets += text === '(' ? 1 : -1;
    } else if (!brackets && /^[A-Za-z;]/.test(text)) {
      words.push({ text: text.toUpperCase(), at, sure: !branches });
    }
  }
  return words;
}

const AFTER_CONDITIONS = new Set(['GROUP', 'HAVING', 'ORDER', 'OPTION', ';']);

/** Adds a condition or a join where it belongs. Null if the query is too unusual to be sure. */
export function placeInSql(code: string, text: string, place: 'filter' | 'join'): Placed | null {
  const words = mainWords(code);
  const count = (word: string) => words.filter((w) => w.text === word).length;
  const from = words.find((w) => w.text === 'FROM');
  const where = words.find((w) => w.text === 'WHERE');
  const end = words.find((w) => from && w.at > from.at && AFTER_CONDITIONS.has(w.text));
  // A second query, or an "or" that a new condition would change the meaning of, needs a person to decide.
  if (!from || count('SELECT') !== 1 || count('WHERE') > 1 || ['UNION', 'EXCEPT', 'INTERSECT'].some(count) || words.some((w) => w.text === 'OR') || [where, end].some((w) => w && !w.sure)) {
    return null;
  }
  if (place === 'join') {
    return insertLine(code, text, where?.at ?? end?.at ?? code.length);
  }
  const lead = where ? '  ' : text.startsWith('AND ') ? 'WHERE ' : 'WHERE 1 = 1\n  ';
  return insertLine(code, lead + (where || !text.startsWith('AND ') ? text : text.slice(4)), end?.at ?? code.length);
}

/** Puts text on a line of its own. */
function insertLine(code: string, text: string, at: number): Placed {
  const [before, after] = [code.slice(0, at).trimEnd(), code.slice(at).trimStart()];
  const start = before ? `${before}\n` : '';
  return { code: `${start}${text}${after ? `\n${after}` : ''}`, from: start.length, to: start.length + text.length };
}

export function insertAt(code: string, text: string, at: number): Placed {
  return { code: code.slice(0, at) + text + code.slice(at), from: at, to: at + text.length };
}

/** Leaves a condition out when nothing is chosen. Null if the line is not a condition of its own. */
export function guardLine(code: string, line: number, name: string): string | null {
  const lines = code.split('\n');
  const text = lines[line - 1] ?? '';
  const condition = text.trim();
  if (!/^AND\b/i.test(condition) || condition.includes('{%')) {
    return null;
  }
  lines[line - 1] = `${text.slice(0, text.length - text.trimStart().length)}{% if ${name} %} ${condition} {% endif %}`;
  return lines.join('\n');
}

/** Lets a comparison with one value take several. */
export function compareWithMany(code: string, line: number, name: string, dax: boolean): string | null {
  const lines = code.split('\n');
  const before = lines[line - 1] ?? '';
  const after = before.replace(new RegExp(String.raw`(?<![<>!])=\s*\{\{\s*${name}\s*\}\}`), dax ? `IN {{{ ${name} }}}` : `IN ({{ ${name} }})`);
  lines[line - 1] = after;
  return after === before ? null : lines.join('\n');
}

const NOT_COLUMNS = new Set(('SELECT FROM WHERE AND OR NOT IN IS NULL AS ON JOIN LEFT RIGHT INNER OUTER FULL CROSS GROUP ORDER BY HAVING TOP DISTINCT UNION ALL CASE WHEN THEN ELSE END LIKE BETWEEN EXISTS ASC DESC WITH OVER '
  + 'PARTITION OPTION OFFSET FETCH NEXT ROWS ONLY').split(' '));

/** Names in a query that look like columns, to offer when a condition is added. */
export function columnsIn(code: string): string[] {
  const all = pieces(code);
  const names = all.flatMap(({ text, at }, i) => {
    const [before, next] = [all[i - 1], all[i + 1]];
    if (text.startsWith("'")) {
      // A DAX column follows straight after the name of its table.
      return next?.text.startsWith('[') && next.at === at + text.length ? [text + next.text] : [];
    }
    if (text.startsWith('[')) {
      return before?.text.startsWith("'") ? [] : [/^\[\w+\]$/.test(text) ? text.slice(1, -1) : text];
    }
    const isName = /^[A-Za-z_]/.test(text) && next?.text !== '(' && !NOT_COLUMNS.has(text.toUpperCase());
    return isName && !['FROM', 'JOIN', 'AS'].includes(before?.text.toUpperCase() ?? '') ? [text] : [];
  });
  return [...new Set(names)];
}

/** How each kind of step reads a choice. */
export function readings(input: InputSpec): { where: string; code: string; note: string }[] {
  const { name } = input;
  const column = input.columns[0]?.name ?? 'value';
  const kind = { TEXT: 'text', DATE: 'text such as 2026-01-30', INTEGER: 'a number', DECIMAL: 'a number', BOOLEAN: 'true or false', TABLE: '' }[input.type];
  if (input.type === 'TABLE') {
    return [
      { where: 'SQL', code: `JOIN {{ ${name} }} AS n ON n.[key] = …`, note: 'as a table' },
      { where: 'SQL, DAX', code: `{% for r in ${name} %} {{ r.key }} {{ r.${column} }} {% endfor %}`, note: 'row by row' },
      { where: 'Groovy', code: `inputs.${name}.each { it.key; it.${column} }`, note: 'a list of rows' },
    ];
  }
  return [
    { where: 'SQL', code: input.multiple ? `IN ({{ ${name} }})` : `{{ ${name} }}`, note: '' },
    { where: 'DAX', code: input.multiple ? `IN {{{ ${name} }}}` : `{{ ${name} }}`, note: '' },
    { where: 'Groovy', code: `inputs.${name}`, note: input.multiple ? `a list, each ${kind}` : mayBeEmpty(input) ? `${kind}, or null` : kind },
    ...(input.multiple ? [] : [{ where: 'File path', code: `{{ ${name} }}`, note: '' }]),
  ];
}

/** Writes a value the way a Groovy script would. */
export function groovy(value: unknown, indent = ''): string {
  const deeper = `${indent}  `;
  if (Array.isArray(value)) {
    return value.some((v) => typeof v === 'object') ? `[\n${value.map((v) => deeper + groovy(v, deeper)).join(',\n')}\n${indent}]` : `[${value.map((v) => groovy(v)).join(', ')}]`;
  }
  if (value && typeof value === 'object') {
    const entries = Object.entries(value);
    return indent ? `[${entries.map(([k, v]) => `${k}: ${groovy(v)}`).join(', ')}]` : entries.length ? `[\n${entries.map(([k, v]) => `${deeper}${k}: ${groovy(v, deeper)}`).join(',\n')}\n]` : '[:]';
  }
  return typeof value === 'string' ? `'${value.replaceAll('\\', '\\\\').replaceAll("'", String.raw`\'`)}'` : String(value);
}

/** A script to start from, which passes on what it reads. */
export function starter(earlier: { id: string; names: string[] }[]): string {
  const first = earlier[0];
  if (!first) {
    return "emit(name: 'value')";
  }
  const names = first.names.length ? first.names : ['name'];
  const key = (name: string) => (/^[A-Za-z_]\w*$/.test(name) ? name : `'${name}'`);
  return `eachRow('${first.id}') { row ->\n    emit(\n${names.map((n) => `        ${key(n)}: row.${key(n)}`).join(',\n')}\n    )\n}`;
}
