// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding, outputBinding } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Api } from './core/api';
import { Definition, InputSpec, InputUse, InputValues, ListItem, StepSpec, ToolReview, Widget } from './core/models';
import { advise, Finding, readingOrder } from './designer/advice';
import { CodeBox } from './designer/code-box';
import { complete } from './designer/completion';
import { DesignState } from './designer/design-state';
import { fromLists, newInput, PALETTE } from './designer/palette';
import { TYPING_MS } from './designer/reviewer';
import { columnsIn, compareWithMany, groovy, guardLine, placeInSql, readings, recipes, starter } from './designer/snippets';
import { arrange, fieldKey, shownKey } from './flow/flow-layout';
import { renameChoice } from './flow/step-types';
import { Designer } from './pages/designer';
import { widget } from './tool-ui/standard-page';

const step = (id: string, type: StepSpec['type'], code: string, more: Partial<StepSpec> = {}): StepSpec => ({ id, name: null, type, connection: 'sales', code, format: null, dependsOn: [], ...more });
const countries = newInput({ name: 'countries', label: 'Countries', multiple: true, required: false, list: 'Countries', help: 'None means all' });
const day = newInput({ name: 'day', label: 'Day', type: 'DATE', required: true });
const LISTS: Record<string, ListItem[]> = {
  Countries: [{ value: 'IT', label: 'Italy', group: 'EU' }, { value: 'JP', label: 'Japan', group: 'ASIA' }],
  Regions: [{ value: 'EU', label: 'Europe', group: null }, { value: 'ASIA', label: 'Asia', group: null }],
};

describe('ways to use a choice in a step', () => {
  const texts = (input: InputSpec, type: StepSpec['type']) => Object.fromEntries(recipes(input, step('a', type, '')).map((r) => [r.id, r.make('c')]));

  it('writes SQL that copes with an empty choice', () => {
    expect(texts(countries, 'SQL')['in']).toBe('{% if countries %} AND c IN ({{ countries }}) {% endif %}');
    expect(texts(day, 'SQL')).toEqual({ equal: 'AND c = {{ day }}', least: 'AND c >= {{ day }}', most: 'AND c <= {{ day }}', value: '{{ day }}' });
    expect(texts(newInput({ name: 'word' }), 'SQL')['contains']).toContain("LIKE '%' + {{ word }} + '%'");
    expect(texts(newInput({ name: 'by', list: 'Breakdowns' }), 'SQL')['value']).toBe('{{ by }}');
    expect(texts(newInput({ name: 'all', type: 'BOOLEAN' }), 'SQL')).toEqual({ part: '{% if all %} … {% endif %}' });
    const table = newInput({ name: 'notches', type: 'TABLE', parent: 'countries', columns: [{ name: 'notch', label: null, type: 'INTEGER', defaultValue: '0', min: null, max: null }] });
    expect(texts(table, 'SQL')['join']).toBe('LEFT JOIN {{ notches }} AS notches ON notches.[key] = c');
    expect(texts(table, 'SQL')['repeat']).toContain('{{ row.notch }}');
    expect(texts(table, 'DAX')).toEqual({ value: '{{{ notches }}}' });
    expect(texts(table, 'SCRIPT')['map']).toBe('def notches = inputs.notches.collectEntries { [it.key, it.notch] }');
  });

  it('suits the kind of step', () => {
    expect(texts(countries, 'DAX')['in']).toBe('{% if countries %}, KEEPFILTERS(TREATAS({{{ countries }}}, c)){% endif %}');
    expect(texts(day, 'DAX')['least']).toBe(', FILTER(ALL(c), c >= {{ day }})');
    expect(texts(newInput({ name: 'all', type: 'BOOLEAN' }), 'DAX')).toHaveProperty('part');
    expect(texts(countries, 'SCRIPT')).toEqual({ skip: 'if (inputs.countries && !(row.c in inputs.countries)) { return }', value: 'inputs.countries' });
    expect(texts(day, 'STORAGE')).toEqual({ value: '{{ day }}' });
    expect(texts(countries, 'STORAGE')).toEqual({});
    expect(texts(day, 'DOCUMENT')).toEqual({ value: '{{ day }}' });
    expect(texts(day, 'LIST')).toEqual({});
  });

  it('puts a condition where it belongs', () => {
    const put = (code: string, text = 'AND a = 1', place: 'filter' | 'join' = 'filter') => placeInSql(code, text, place)?.code;
    expect(put('SELECT a FROM t GROUP BY a')).toBe('SELECT a FROM t\nWHERE a = 1\nGROUP BY a');
    expect(put('SELECT a FROM t', '{% if x %} AND a = 1 {% endif %}')).toBe('SELECT a FROM t\nWHERE 1 = 1\n  {% if x %} AND a = 1 {% endif %}');
    expect(put("SELECT a FROM t WHERE b = 'ORDER BY' -- GROUP\nORDER BY a")).toBe("SELECT a FROM t WHERE b = 'ORDER BY' -- GROUP\n  AND a = 1\nORDER BY a");
    expect(put('SELECT a FROM t WHERE b IN (SELECT b FROM u WHERE c = 1) {% if x %} AND d = 1 {% endif %};')).toContain('{% endif %}\n  AND a = 1\n;');
    expect(put('SELECT a FROM t WHERE b = 1', 'LEFT JOIN u ON 1 = 1', 'join')).toBe('SELECT a FROM t\nLEFT JOIN u ON 1 = 1\nWHERE b = 1');
    for (const unusual of ['', 'SELECT 1', 'SELECT a FROM t UNION ALL SELECT a FROM u', 'SELECT a FROM t WHERE a = 1 OR b = 2', 'SELECT a FROM t {% if x %} WHERE b = 1 {% endif %}']) {
      expect(put(unusual)).toBeUndefined();
    }
  });

  it('repairs a line', () => {
    expect(guardLine('WHERE 1 = 1\n  AND a IN ({{ x }})', 2, 'x')).toBe('WHERE 1 = 1\n  {% if x %} AND a IN ({{ x }}) {% endif %}');
    expect([guardLine('WHERE a = {{ x }}', 1, 'x'), guardLine('a', 9, 'x')]).toEqual([null, null]);
    expect(compareWithMany('WHERE a = {{ x }}', 1, 'x', false)).toBe('WHERE a IN ({{ x }})');
    expect(compareWithMany('FILTER(t, t[a] = {{ x }})', 1, 'x', true)).toBe('FILTER(t, t[a] IN {{{ x }}})');
    expect(compareWithMany('WHERE a >= {{ x }}', 1, 'x', false)).toBeNull();
  });

  it('finds columns to offer', () => {
    expect(columnsIn("SELECT h.country, SUM(amount) AS total FROM holding h WHERE kind = 'x' AND {{ day }} = 1")).toEqual(['h.country', 'amount', 'h', 'kind']);
    expect(columnsIn("EVALUATE FILTER('Fact', 'Fact'[Country] = 1)")).toContain("'Fact'[Country]");
    expect(columnsIn("SELECT [region], [My Amount], 'it''s' FROM t -- [no] don't\nWHERE /* old */ kind = 1")).toEqual(['region', '[My Amount]', 'kind']);
    expect(columnsIn("SELECT region FROM t WHERE kind = 'unfinished")).toContain('kind');
  });

  it('renames a choice in every kind of step', () => {
    const renamed = (type: StepSpec['type'], code: string) => renameChoice(step('a', type, code), 'day', 'cob');
    expect(renamed('SQL', "WHERE d = {{ day }} AND n = {{ day.size }} AND t = 'day' AND daytime = day")).toBe("WHERE d = {{ cob }} AND n = {{ cob.size }} AND t = 'day' AND daytime = day");
    expect(renamed('DAX', '{% if day %} {{ day }} {% endif %}')).toBe('{% if cob %} {{ cob }} {% endif %}');
    expect(renamed('SCRIPT', "inputs.day + inputs['day'] + inputs.days + day")).toBe("inputs.cob + inputs['cob'] + inputs.days + day");
    expect(renamed('STORAGE', 'limits/{{ day }}/{{ days }}.csv')).toBe('limits/{{ cob }}/{{ days }}.csv');
    expect(renamed('DOCUMENT', 'Report {{ day }}')).toBe('Report {{ cob }}');
  });
});

describe('writing code', () => {
  const usable = { inputs: [countries, day, newInput({ name: 'notches', type: 'TABLE', columns: [{ name: 'notch', label: null, type: 'INTEGER', defaultValue: '0', min: null, max: null }] })], earlier: [{ id: 'load', names: ['country', 'amount'] }] };
  const offered = (code: string, type: StepSpec['type'], asked = false) => complete(code, code.length, type, usable, asked)?.options.map((o) => o.text) ?? [];

  it('suggests what can be used at the cursor', () => {
    expect(offered('WHERE d = {{ d', 'SQL')).toEqual(['day']);
    expect(offered('{{ ', 'SQL')).toEqual(['countries', 'day', 'notches', 'load']);
    expect(offered('{% ', 'SQL')).toContain('endif');
    expect(offered('{% if c', 'DAX')).toEqual(['countries']);
    expect(offered('{{ load.', 'DAX')).toEqual(['country', 'amount']);
    expect(offered('{{ day | ', 'SQL')).toContain('column');
    expect([offered('SELECT d', 'SQL'), offered('{{ day }} d', 'SQL')]).toEqual([[], []]);
    expect(offered('SELECT ', 'SQL', true)).toContain('{{ day }}');
    expect(offered('limits/{{ d', 'STORAGE')).toEqual(['day']);
    expect(offered('inputs.', 'SCRIPT')).toEqual(['countries', 'day', 'notches']);
    expect(offered("eachRow('", 'SCRIPT')).toEqual(['load']);
    expect(offered('emit(a: row.am', 'SCRIPT')).toEqual(['amount']);
    expect(offered('it.', 'SCRIPT')).toEqual(['country', 'amount', 'key', 'notch']);
    expect(offered('ea', 'SCRIPT')).toEqual(["eachRow('load') { row ->  }"]);
  });

  it('shows choices as a script gets them', () => {
    expect(groovy({ countries: ['IT', "l'x"], day: null, level: 45, on: false, notches: [{ key: 'IT', notch: -1 }] }))
      .toBe("[\n  countries: ['IT', 'l\\'x'],\n  day: null,\n  level: 45,\n  on: false,\n  notches: [\n    [key: 'IT', notch: -1]\n  ]\n]");
    expect(groovy({})).toBe('[:]');
    expect(readings(countries).map((r) => r.code)).toEqual(['IN ({{ countries }})', 'IN {{{ countries }}}', 'inputs.countries']);
    expect(readings(newInput({ name: 'n', type: 'INTEGER', required: false })).find((r) => r.where === 'Groovy')?.note).toBe('a number, or null');
    expect(readings(usable.inputs[2] as InputSpec).at(-1)?.code).toContain('it.notch');
    expect(starter([{ id: 'load', names: ['country', 'Total Amount'] }])).toContain("'Total Amount': row.'Total Amount'");
    expect([starter([{ id: 'load', names: [] }]), starter([])]).toEqual([expect.stringContaining('name: row.name'), "emit(name: 'value')"]);
  });

  it('completes names with the keyboard and colours the text', async () => {
    const changed = vi.fn();
    const fixture = TestBed.createComponent(CodeBox, { bindings: [inputBinding('code', () => "-- all\nSELECT 'x', 1 FROM {{ day }}\n\n{{ co"), inputBinding('type', () => 'SQL'), inputBinding('usable', () => usable), inputBinding('faults', () => [2]), outputBinding('changed', changed)] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();
    const kinds = [...root.querySelectorAll('.line span')].filter((e) => e.className).map((e) => `${e.className}:${e.textContent}`);
    expect(kinds).toEqual(['comment:-- all', 'word:SELECT', "text:'x'", 'number:1', 'word:FROM', 'tag:{{ day }}']);
    expect([...root.querySelectorAll('.line')].map((l) => l.classList.contains('fault'))).toEqual([false, true, false, false]);
    const area = root.querySelector('textarea') as HTMLTextAreaElement;
    const press = async (key: string, ctrlKey = false) => { area.dispatchEvent(new KeyboardEvent('keydown', { key, ctrlKey })); await fixture.whenStable(); };
    area.setSelectionRange(area.value.length, area.value.length);
    area.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(root.querySelector('[role=option]')?.textContent).toContain('countries');
    await press('Escape');
    expect(root.querySelector('[role=option]')).toBeNull();
    await press(' ', true);
    await press('ArrowDown');
    await press('Enter');
    expect(changed).toHaveBeenLastCalledWith(expect.stringMatching(/\{\{ countries$/));
    root.remove();
  });
});

describe('advice', () => {
  const uses = (name: string, more: Partial<InputUse> = {}): InputUse => ({ step: 'load', name, line: 1, guarded: true, compared: false, ...more });
  const fields = (...inputs: InputSpec[]) => inputs.map((i, n) => widget(`f_${i.name}`, 'INPUT', { x: (n % 4) * 3, y: Math.floor(n / 4) * 2, w: 3, h: 2 }, { input: i.name }));
  const run = (y: number) => widget('run', 'RUN', { x: 0, y, w: 12, h: 1 });
  const grid = widget('grid', 'GRID', { x: 0, y: 20, w: 12, h: 8 }, { step: 'load', title: 'By country' });

  function look(definition: Partial<Definition>, review: Partial<ToolReview> = {}, lists = LISTS): { found: Finding[]; texts: string; fix: (label: string) => Definition } {
    const full: Definition = { schemaVersion: 1, inputs: [], steps: [step('load', 'SQL', 'SELECT 1')], page: { widgets: [run(18), grid, ...fields(...(definition.inputs ?? []))] }, ...definition };
    const found = advise({ definition: full, review: { problems: [], uses: [], cases: [], ...review }, trials: [{ id: 'now', name: 'Chosen now' }, { id: 'least', name: 'Only what is required' }], lists });
    return {
      found, texts: found.map((f) => f.text).join('\n'),
      fix: (label) => {
        const design = new DesignState();
        design.open(full);
        const fix = found.find((f) => f.fix?.label === label)?.fix;
        if (!fix) {
          throw new Error(`No fix ${label} in ${found.map((f) => f.fix?.label).join()}`);
        }
        fix.apply(design);
        return design.definition() as Definition;
      },
    };
  }

  it('has nothing to say about a good tool', () => {
    expect(look({ inputs: [countries, day] }, { uses: [uses('countries'), uses('day')] }).texts).toBe('');
  });

  it('adds the field that a query already uses', () => {
    const steps = [step('load', 'SQL', 'SELECT a FROM t WHERE c IN ({{ country }}) AND n > {{ least }} AND d = {{ cob_date }}')];
    const problem = (name: string) => [`Step 'load' uses '${name}', which is not an input or a step (line 1)`];
    const added = (name: string) => look({ steps }, { problems: problem(name) }).fix(`Add a field for ${name}`);
    expect(added('country').inputs[0]).toMatchObject({ name: 'country', label: 'Country', multiple: true, required: false, type: 'TEXT' });
    expect(added('least').inputs[0]).toMatchObject({ type: 'DECIMAL', required: true });
    const page = added('cob_date');
    expect(page.inputs[0]).toMatchObject({ type: 'DATE', label: 'Cob date' });
    expect(page.page?.widgets.map((w) => w.type)).toContain('INPUT');
  });

  it('turns problems into ways out', () => {
    const steps = [step('load', 'SQL', 'SELECT 1'), step('sum', 'SCRIPT', "rows('load')")];
    expect(look({ steps }, { problems: ["Step 'sum' reads step 'load' but is not linked to it"] }).fix('Link them').steps[1]?.dependsOn).toEqual(['load']);
    expect(look({ inputs: [day], page: { widgets: [grid] } }, { problems: ["Required input 'day' is not on the page"] }).fix('Put it on the page').page?.widgets.some((w) => w.input === 'day')).toBe(true);
    expect(look({ page: { widgets: [grid] } }, { problems: ['Add a Run button to the page'] }).fix('Add it').page?.widgets.some((w) => w.type === 'RUN')).toBe(true);
    expect(look({ page: { widgets: [run(0)] } }).fix('Show it in a grid').page?.widgets.find((w) => w.type === 'GRID')?.step).toBe('load');
  });

  it('says which choices make a query go wrong', () => {
    const bad = { stepId: 'load', query: 'SELECT', problem: "The query ends after 'WHERE'", waiting: false };
    const good = { ...bad, problem: null };
    expect(look({}, { cases: [{ problem: null, inputs: {}, steps: [good] }, { problem: null, inputs: {}, steps: [bad] }] }).texts).toContain('with “only what is required”');
    expect(look({}, { cases: [{ problem: null, inputs: {}, steps: [bad] }, { problem: null, inputs: {}, steps: [bad] }] }).texts).not.toContain('with “');
    expect(look({}, { cases: [{ problem: null, inputs: {}, steps: [{ ...bad, waiting: true }] }] }).texts).toBe('');
  });

  it('notices choices that do nothing or too much', () => {
    expect(look({ inputs: [day] }).found[0]).toMatchObject({ level: 'WARNING', connect: true, widget: 'f_day' });
    const steps = [step('load', 'SQL', 'SELECT 1 FROM t WHERE 1 = 1\nAND c IN ({{ countries }})')];
    const careless = look({ inputs: [countries], steps }, { uses: [uses('countries', { guarded: false, line: 2 })] });
    expect(careless.texts).toContain('is left empty, “load” finds nothing (line 2)');
    expect(careless.fix('Filter only when something is chosen').steps[0]?.code).toContain('{% if countries %}');
    expect(look({ inputs: [countries] }, { uses: [uses('countries', { guarded: false })] }).fix('Make it a field that must be filled in').inputs[0]?.required).toBe(true);
    const compared = look({ inputs: [countries], steps: [step('load', 'SQL', 'SELECT 1 FROM t WHERE c = {{ countries }}')] }, { uses: [uses('countries', { compared: true })] });
    expect(compared.fix('Use IN').steps[0]?.code).toContain('IN ({{ countries }})');
    expect(look({ inputs: [day], page: { widgets: [run(0), grid] } }, { uses: [uses('day')] }).texts).toBe('');
    expect(look({ inputs: [countries], page: { widgets: [run(0), grid] } }, { uses: [uses('countries')] }).texts).toContain('not on the page');
  });

  it('helps to make fields follow from each other', () => {
    const regions = newInput({ name: 'regions', label: 'Regions', multiple: true, required: false, list: 'Regions', help: 'None means all' });
    const both = [uses('countries'), uses('regions')];
    expect(look({ inputs: [regions, countries] }, { uses: both }).fix('Link the two fields').inputs[1]?.parent).toBe('regions');
    expect(look({ inputs: [regions, { ...countries, parent: 'regions' }] }, { uses: [uses('countries')] }).texts).toContain('only shortens the choices in “Countries”');
    expect(look({ inputs: [countries] }, { uses: both }, { Countries: [] }).texts).toContain('has no values in test');
  });

  it('thinks of the people who use the tool', () => {
    const dates = { ...day, list: 'Dates' };
    expect(look({ inputs: [dates] }, { uses: [uses('day')] }).fix('Start with the latest').inputs[0]?.initial).toBe('LATEST');
    expect(look({ inputs: [{ ...dates, initial: 'LATEST' }] }, { uses: [uses('day')] }).texts).toBe('');
    expect(look({ inputs: [{ ...countries, label: null, help: null }] }, { uses: [uses('countries')] }).texts).toContain('People see the name “countries”');
    expect(look({ inputs: [{ ...countries, help: null }] }, { uses: [uses('countries')] }).fix('Add “None means all”').inputs[0]?.help).toBe('None means all');
    expect(look({ inputs: [countries, { ...countries, name: 'more' }] }, { uses: [uses('countries'), uses('more')] }).texts).toContain('Two fields are called');
    const word = newInput({ name: 'word', label: 'Word', required: true });
    const typed = (code: string) => look({ inputs: [word], steps: [step('load', 'SQL', code)] }, { uses: [uses('word', { compared: true })] }).texts;
    expect(typed('SELECT 1 FROM t WHERE a = {{ word }}')).toContain('must type “Word” exactly');
    expect(typed('SELECT 1 FROM t WHERE a > {{ word }}')).toBe('');
  });

  it('looks at the page as a whole', () => {
    const many = Array.from({ length: 9 }, (_, i) => newInput({ name: `n${i}`, label: `Number ${i}`, required: true }));
    expect(look({ inputs: many }, { uses: many.map((i) => uses(i.name)) }).texts).toContain('9 fields in one place');
    const late = look({ inputs: [day], page: { widgets: [run(0), widget('f_day', 'INPUT', { x: 0, y: 1, w: 3, h: 2 }, { input: 'day' }), grid] } }, { uses: [uses('day')] });
    expect(late.fix('Move the button below it').page?.widgets.find((w) => w.type === 'RUN')?.y).toBe(3);
    const poor: Widget[] = [run(0), grid, widget('c', 'CHART', { x: 0, y: 40, w: 6, h: 2 }, { step: 'load', title: 'Chart' }), widget('f', 'FIGURE', { x: 6, y: 40, w: 3, h: 2 }, { step: 'load', title: 'Loss' })];
    const page = look({ page: { widgets: poor } });
    expect(page.texts).toMatch(/needs a column across[\s\S]*needs a column\.[\s\S]*words that say what it is/);
    expect(page.fix('Make it taller').page?.widgets.find((w) => w.id === 'c')?.h).toBe(5);
  });

  it('reads a page through its panels and tabs', () => {
    const inside = (id: string, parent: string, tab: number) => ({ ...widget(id, 'TEXT', { x: 0, y: 0, w: 1, h: 1 }), parent, tab });
    const page = [run(9), inside('b', 'tabs', 1), inside('a', 'tabs', 0), widget('tabs', 'TABS', { x: 0, y: 0, w: 12, h: 4 })];
    expect(readingOrder(page).map((w) => w.id)).toEqual(['tabs', 'a', 'b', 'run']);
  });
});

describe('workbench', () => {
  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); });
  });

  const find = (root: ParentNode, selector: string, text = ''): HTMLElement => {
    const found = [...root.querySelectorAll<HTMLElement>(selector)].find((e) => (e.textContent ?? '').trim().startsWith(text));
    if (!found) {
      throw new Error(`No ${selector} with "${text}"`);
    }
    return found;
  };
  const settled = async (fixture: ComponentFixture<unknown>) => { await fixture.whenStable(); await new Promise((r) => setTimeout(r, 5)); await fixture.whenStable(); };

  async function open(stage = 'DRAFT', definition: Definition = { schemaVersion: 1, inputs: [], steps: [] }) {
    // Answers as the server would for a query that uses countries.
    const review = vi.fn((d: Definition, cases: InputValues[]) => Promise.resolve<ToolReview>({
      problems: d.steps.length ? [] : ['Add at least one step'],
      uses: d.steps.filter((s) => s.code.includes('countries')).map((s) => ({ step: s.id, name: 'countries', line: 3, guarded: true, compared: false })),
      cases: cases.map((c) => ({ problem: null, inputs: { ...c, level: 45 }, steps: d.steps.map((s) => ({ stepId: s.id, query: `${s.code} -- ${JSON.stringify(c)}`, problem: null, waiting: false })) })),
    }));
    const saveDraft = vi.fn().mockResolvedValue({ revision: 2, problems: [] });
    const startRun = vi.fn().mockRejectedValue(new Error('stop here'));
    const newDraft = vi.fn().mockResolvedValue({ version: 2 });
    const createTool = vi.fn().mockResolvedValue({ id: 'n' });
    const api = {
      review, saveDraft, startRun, tool: () => Promise.resolve({ id: 't', name: 'New', description: '', liveVersion: null, kind: 'TOOL' }),
      version: () => Promise.resolve({ version: 1, stage, revision: 1, definition }), promote: () => Promise.resolve(), runs: () => Promise.resolve([]), versions: () => Promise.resolve([{ version: 1, stage }]), newDraft, createTool, tools: () => Promise.resolve([{ id: 'l', name: 'Countries' }, { id: 'd', name: 'Business dates' }]),
      choices: (name: string) => Promise.resolve({ items: LISTS[name] ?? [], loading: false, problem: null }),
      dataSources: () => Promise.resolve([{ name: 'sales', type: 'SQLSERVER', description: 'Trades' }, { name: 'cube', type: 'ANALYSIS_SERVICES', description: '' }, { name: 'files', type: 'STORAGE', description: '' }]),
    };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: api }, { provide: TYPING_MS, useValue: 0 }] });
    const fixture = TestBed.createComponent(Designer, { bindings: [inputBinding('id', () => 't'), inputBinding('version', () => '1')] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await settled(fixture);
    const click = async (selector: string, text = '') => { find(root, selector, text).click(); await settled(fixture); };
    const enter = async (element: HTMLElement, value: string) => {
      (element as HTMLInputElement).value = value;
      element.dispatchEvent(new Event('input'));
      element.dispatchEvent(new Event('change'));
      await settled(fixture);
    };
    const item = async (label: string) => {
      [...root.querySelectorAll<HTMLElement>('aside .item')].find((e) => e.lastChild?.textContent === label)?.click();
      await settled(fixture);
    };
    return { fixture, root, click, enter, item, saveDraft, startRun, newDraft, createTool, review, design: fixture.debugElement.injector.get(DesignState) };
  }

  it('takes a choice from the page to the query', async () => {
    const { root, click, enter, design, saveDraft, startRun, fixture, item } = await open();
    await item('Countries');
    expect(design.inputs()[0]).toMatchObject({ name: 'countries', list: 'Countries', multiple: true });
    await click('app-findings button', 'Connect it');
    expect(find(root, 'app-connect').textContent).toContain('Add a query below first');
    await enter(find(root, 'select[aria-label="Add a step"]'), 'sales');
    await enter(find(root, 'app-code-box textarea'), 'SELECT country, amount\nFROM trade\nORDER BY amount');
    expect([...root.querySelectorAll('#step-columns option')].map((o) => (o as HTMLOptionElement).value)).toContain('country');
    await enter(find(root, 'app-connect input'), 'country');
    await click('app-connect button', 'Put it in');
    expect(design.definition()?.steps[0]?.code).toBe('SELECT country, amount\nFROM trade\nWHERE 1 = 1\n  {% if countries %} AND country IN ({{ countries }}) {% endif %}\nORDER BY amount');
    expect(root.querySelectorAll('app-code-box .mine')).toHaveLength(2);
    expect(find(root, 'app-canvas .about').textContent).toBe('countries → query');
    expect(find(root, 'app-connect').textContent).toContain('query, line 3');
    await click('.chip', 'Everything filled in');
    expect(find(root, '.json').textContent).toContain('["IT","JP"]');
    expect(find(root, 'pre[aria-label="Query with these choices"]').textContent).toContain('"IT"');
    await click('.dock [role=tab]', 'Checks');
    await click('.dock app-findings button', 'Show it in a grid');
    expect(design.widgets().some((w) => w.type === 'GRID')).toBe(true);
    await click('mat-button-toggle button', 'Try it');
    await click('app-page-view button', 'Run');
    expect([saveDraft, startRun].map((f) => f.mock.calls.length)).toEqual([1, 1]);
    await click('app-page-header button', 'Run');
    expect([saveDraft, startRun].map((f) => f.mock.calls.length)).toEqual([1, 2]);
    expect(find(root, '.dock').textContent).toContain('stop here');
    design.updateInput(design.inputs()[0]?.name ?? '', (i) => Object.assign(i, { required: true, defaultValue: null }));
    await click('mat-button-toggle button', 'Steps');
    await click('app-page-header button', 'Run');
    expect(startRun).toHaveBeenCalledTimes(2);
    expect(find(root, '.dock').textContent).toContain('To run it, first choose');
    expect(root.querySelector('app-page-view')).toBeTruthy();
    design.undo();
    await fixture.whenStable();
    expect(fixture.componentInstance.canLeave()).toBe(true);
    root.remove();
  });

  it('selects the same field in the data, the query and the page', async () => {
    const definition: Definition = { schemaVersion: 1, inputs: [countries, day], steps: [step('load', 'SQL', 'SELECT 1\nWHERE d = {{ day }}')], page: { widgets: [widget('p', 'PANEL', { x: 0, y: 0, w: 12, h: 4 }),
      { ...widget('f1', 'INPUT', { x: 0, y: 0, w: 3, h: 2 }, { input: 'countries' }), parent: 'p' }, { ...widget('f2', 'INPUT', { x: 3, y: 0, w: 3, h: 2 }, { input: 'day' }), parent: 'p' }, widget('run', 'RUN', { x: 0, y: 4, w: 12, h: 1 })] } };
    const { root, click, design } = await open('DRAFT', definition);
    expect(find(root, '.json .use').textContent).toBe('{{ countries }}');
    await click('.json button', '"countries"');
    expect(design.selectedId()).toBe('f1');
    const area = find(root, 'app-code-box textarea') as HTMLTextAreaElement;
    area.setSelectionRange(22, 22);
    await click('app-code-box textarea');
    expect(design.selectedId()).toBe('f2');
    await click('.dock [role=tab]', 'Checks');
    await click('.dock app-findings button', 'Show me');
    expect(design.selectedId()).toBe('f1');
    await click('.dock button', 'Hide');
    expect(root.querySelector('app-findings li .do button')).not.toBeNull();
    root.remove();
  });

  it('only shows a version that can no longer change', async () => {
    const { root, click, newDraft, design, item: add } = await open('LIVE', { schemaVersion: 1, inputs: [countries], steps: [step('load', 'SCRIPT', 'inputs.countries')], page: { widgets: [widget('f', 'INPUT', { x: 0, y: 0, w: 3, h: 2 }, { input: 'countries' }), widget('run', 'RUN', { x: 0, y: 2, w: 12, h: 1 })] } });
    expect((find(root, 'app-code-box textarea') as HTMLTextAreaElement).readOnly).toBe(true);
    expect(root.querySelector('select[aria-label="Add a step"]')).toBeNull();
    expect(find(root, 'pre[aria-label="Object with these choices"]').textContent).toBe('inputs = [\n  countries: [],\n  level: 45\n]');
    const before = design.definition();
    const box = find(root, '[data-widget="f"]');
    box.focus();
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Delete', bubbles: true }));
    await add('Slider');
    expect(design.selectedId()).toBe('f');
    expect([...root.querySelectorAll('.item, app-settings input')].filter((e) => e.matches(':enabled')).map((e) => e.textContent)).toEqual([]);
    await click('[role=tab]', 'Data');
    expect(root.querySelector('[data-tour-id=connect-field]')).toBeNull();
    design.remove('f');
    expect(design.definition()).toBe(before);
    await click('mat-button-toggle button', 'Try it');
    expect(find(root, 'app-page-header').textContent).toContain('Change it in a new version');
    await click('mat-button-toggle button', 'Page');
    await click('.fixed button', 'Change it in a new version');
    expect(newDraft).toHaveBeenCalledWith('t', 1);
    root.remove();
  });

  it('makes dropdowns, radio buttons, checkboxes and sliders', async () => {
    const { root, click, enter, design, saveDraft, createTool, fixture, item: add } = await open();
    expect(find(root, '.start').textContent).toContain('a dropdown, a slider or a checkbox');
    const setting = (label: string) => find(find(root, 'app-settings'), 'label', label).querySelector<HTMLElement>('input, select, textarea') ?? root;
    const field = () => find(root, `[data-widget="${design.selectedId()}"] app-input-field`);
    await add('Dropdown');
    expect(field().textContent).toContain('No choices yet');
    expect(find(root, '.nearby').textContent).toContain('has no choices yet');
    await click('app-new-list button', 'Type the choices here');
    await enter(find(root, 'app-new-list input'), 'Countries');
    await enter(find(root, 'app-new-list textarea'), 'IT, Italy\nJP, Japan');
    await click('app-new-list button', 'Use these choices');
    expect(createTool).toHaveBeenCalledWith('Countries', '', 'LIST');
    expect((saveDraft.mock.calls[0]?.[2] as Definition).list?.items.map((i) => i.label)).toEqual(['Italy', 'Japan']);
    expect(design.inputs()[0]?.list).toBe('Countries');
    await enter(setting('Show as'), 'buttons');
    expect(field().querySelectorAll('input[type=radio]')).toHaveLength(2);
    await add('Checkbox list');
    await enter(setting('Choices from'), 'Countries');
    expect(field().querySelectorAll('input[type=checkbox]')).toHaveLength(2);
    await add('Checkbox');
    expect(field().querySelector('input[type=checkbox]')).not.toBeNull();
    await enter(setting('Show as'), '');
    expect(field().querySelector('select')).not.toBeNull();
    await add('Number box');
    await enter(setting('Show as'), 'slider');
    expect(design.inputs().at(-1)).toMatchObject({ min: 0, max: 100 });
    expect(field().querySelector('input[type=range]')).not.toBeNull();
    await click('mat-button-toggle button', 'Try it');
    const page = find(root, 'app-page-view');
    page.querySelectorAll<HTMLElement>('input[type=radio]')[1]?.click();
    page.querySelectorAll<HTMLElement>('input[type=checkbox]')[0]?.click();
    await settled(fixture);
    expect(find(root, '.json').textContent).toMatch(/"choice": "JP"[\s\S]*"choices": \["IT"\]/);
    root.remove();
  });

  it('programs with blocks: fields, steps and results', async () => {
    const definition: Definition = { schemaVersion: 1, inputs: [countries], steps: [step('load', 'SQL', 'SELECT 1 FROM countries')], page: { widgets: [
      widget('f', 'INPUT', { x: 0, y: 0, w: 3, h: 2 }, { input: 'countries' }), widget('run', 'RUN', { x: 0, y: 2, w: 12, h: 1 }), widget('chart', 'CHART', { x: 0, y: 3, w: 6, h: 8 }, { title: 'By country' })] } };
    const { fixture, root, click, enter, design, saveDraft } = await open('DRAFT', definition);
    await click('mat-button-toggle button', 'Steps');
    const block = (key: string) => find(root, `[data-step="${key}"]`);
    const drag = async (from: string, to: string) => {
      const pointer = (target: EventTarget, name: string, x: number) => target.dispatchEvent(new MouseEvent(name, { clientX: x, clientY: x, button: 0, bubbles: true }));
      document.elementsFromPoint = () => [block(to)];
      pointer(find(block(from), '.port'), 'pointerdown', 0);
      pointer(document, 'pointermove', 60);
      pointer(document, 'pointerup', 60);
      await settled(fixture);
    };
    await drag('load', shownKey('chart'));
    expect(design.widgets().find((w) => w.id === 'chart')?.step).toBe('load');
    expect(find(root, 'app-settings').textContent).toContain('Output: chart');
    await drag(fieldKey('countries'), 'load');
    expect(find(root, 'app-connect').textContent).toContain('inputs.countries');
    block('load').querySelector<HTMLElement>('.face')?.click();
    await settled(fixture);
    await click('app-step-flow .add button', 'Groovy script');
    expect(design.definition()?.steps.map((s) => s.dependsOn)).toEqual([[], ['load']]);
    await click('app-data-flow button', 'Start with an example');
    expect(design.definition()?.steps[1]?.code).toContain("eachRow('load')");
    expect(find(root, 'app-data-flow').textContent).toContain('What the script receives');
    await enter(find(root, 'app-step-fields input'), 'ranked');
    await click('.show button', 'Headline figure');
    expect(design.widgets().at(-1)).toMatchObject({ type: 'FIGURE', step: 'ranked' });
    await click('app-page-header button', 'Undo');
    await click('app-page-header button', 'Undo');
    await click('app-page-header button', 'Undo');
    expect(design.definition()?.steps.map((s) => s.id)).toEqual(['load', 'calculation']);
    globalThis.dispatchEvent(new KeyboardEvent('keydown', { key: 's', ctrlKey: true }));
    await settled(fixture);
    expect(saveDraft).toHaveBeenCalledTimes(1);
    // A text box tells what was typed only when it is left.
    design.selectedId.set('chart');
    await settled(fixture);
    const box = [...root.querySelectorAll<HTMLLabelElement>('app-settings label')].find((l) => l.textContent?.trim() === 'Across')?.querySelector('input');
    const typeInto = (text: string) => {
      box?.focus();
      box?.addEventListener('blur', () => box.dispatchEvent(new Event('change')), { once: true });
      (box as HTMLInputElement).value = text;
    };
    const across = () => design.widgets().find((w) => w.id === 'chart')?.options.x;
    typeInto('sector');
    globalThis.dispatchEvent(new KeyboardEvent('keydown', { key: 's', ctrlKey: true }));
    await settled(fixture);
    expect([across(), document.activeElement === box]).toEqual(['sector', true]);
    expect(saveDraft).toHaveBeenCalledTimes(2);
    typeInto('country');
    find(root, 'app-page-header').dispatchEvent(new MouseEvent('pointerdown', { bubbles: true }));
    expect(across()).toBe('country');
    const split = find(root, '.split');
    split.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp' }));
    await settled(fixture);
    expect(split.getAttribute('aria-valuenow')).toBe('45');
    root.remove();
  });

  it('draws what surrounds the steps', () => {
    const picture = arrange([step('load', 'SQL', ''), step('sum', 'SCRIPT', '', { dependsOn: ['load'] })], {
      fields: [countries], uses: [{ step: 'load', name: 'countries', line: 1, guarded: true, compared: false }, { step: 'sum', name: 'load', line: 1, guarded: true, compared: false }],
      shown: [widget('grid', 'GRID', { x: 0, y: 0, w: 1, h: 1 }, { step: 'sum' }), widget('chart', 'CHART', { x: 0, y: 0, w: 1, h: 1 })],
    });
    expect(picture.lines.map((l) => [l.from, l.to, l.link])).toEqual([['field:countries', 'load', false], ['load', 'sum', true], ['sum', 'shown:grid', false]]);
    const across = [picture.fields[0], picture.boxes[0], picture.boxes[1], picture.shown[0]].map((b) => b?.x ?? 0);
    expect(across).toEqual([...across].sort((a, b) => a - b));
    expect(new Set(across).size).toBe(4);
  });

  it('sets up fields and queries', () => {
    const items = fromLists(['Business dates', 'Länder & Co']).items;
    expect(items.map((i) => i.input)).toMatchObject([{ name: 'business_dates', type: 'DATE', initial: 'LATEST', required: true }, { name: 'l_nder_co', multiple: true }]);
    const design = new DesignState();
    design.open({ schemaVersion: 1, inputs: [], steps: [] });
    const source = { description: '', sandbox: true, live: true, publishedAt: '' };
    expect(([['cube', 'ANALYSIS_SERVICES'], ['files', 'STORAGE'], ['sales', 'SQLSERVER']] as const).map(([name, type]) => design.addQuery({ ...source, name, type }))).toHaveLength(3);
    expect(design.definition()?.steps.map((s) => [s.type, s.connection, s.format])).toEqual([['DAX', 'cube', null], ['STORAGE', 'files', 'CSV'], ['SQL', 'sales', null]]);
    const add = (item: (typeof items)[number] | undefined) => item && design.add(item, design.spaceForNew());
    items.forEach(add);
    add(PALETTE.flatMap((g) => g.items).find((i) => i.label === 'Notch table'));
    expect(design.inputs()[2]).toMatchObject({ parent: 'l_nder_co', label: 'Notches by länder & co' });
    const rows = design.widgets().filter((w) => w.type !== 'RUN').map((w) => w.y + w.h);
    expect(design.widgets().find((w) => w.type === 'RUN')?.y).toBeGreaterThanOrEqual(Math.max(...rows));
  });
});
