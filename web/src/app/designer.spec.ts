// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding, outputBinding, signal, Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Api } from './core/api';
import { Definition, InputSpec, ListItem, ResultPage, RunDetail, TableRow, ToolForm, Version, Widget, WidgetOptions } from './core/models';
import { DesignState } from './designer/design-state';
import { newInput, PALETTE } from './designer/palette';
import { TYPING_MS } from './designer/reviewer';
import { Designer } from './pages/designer';
import { ToolAdmin } from './pages/tool-admin';
import { formatItems, parseItems } from './shared/list-items';
import { formatNumber } from './shared/cells';
import { chartData, chartOption, chartQuery } from './tool-ui/chart-options';
import { ChoicePicker } from './tool-ui/choice-picker';
import { InputField } from './tool-ui/input-field';
import { DatePicker } from './tool-ui/date-picker';
import { settle } from './tool-ui/layout';
import { widget } from './tool-ui/standard-page';
import { TableInput } from './tool-ui/table-input';
import { ToolState } from './tool-ui/tool-state';
import { ToolView } from './tool-ui/tool-view';

const COUNTRIES: ListItem[] = [
  { value: 'IT', label: 'Italy', group: 'Europe' }, { value: 'ES', label: 'Spain', group: 'Europe' }, { value: 'JP', label: 'Japan', group: 'Asia' },
];
const plain = (...values: string[]): ListItem[] => values.map((value) => ({ value, label: null, group: null }));
const NOTCHES = newInput({
  name: 'notches', type: 'TABLE', required: false, parent: 'countries',
  columns: [{ name: 'notch', label: 'Notches', type: 'INTEGER', defaultValue: '0', min: -2, max: 2 }],
});
const INPUTS: InputSpec[] = [
  NOTCHES,
  newInput({ name: 'countries', label: 'Countries', multiple: true, list: 'Countries', parent: 'regions', required: false }),
  newInput({ name: 'regions', label: 'Regions', multiple: true, list: 'Regions', required: false }),
  newInput({ name: 'cob', label: 'Date', type: 'DATE', list: 'Dates', initial: 'LATEST' }),
];
const LISTS: Record<string, ListItem[]> = { Countries: COUNTRIES, Regions: plain('Asia', 'Europe'), Dates: plain('2026-12-30', '2026-12-29', '2026-12-28') };
const RESULT: ResultPage = { columns: [{ name: 'country', type: 'STRING' }, { name: 'loss', type: 'DOUBLE' }], rows: [['IT', '5'], ['ES', '9']], total: 2 };

const runDetail = (status: string, inputs: object = {}, id = 'r1'): RunDetail => ({
  run: { id, toolId: 't', toolName: 'Stress', version: 1, environment: 'LIVE', status, inputs: JSON.stringify(inputs), requestedBy: 'sam',
    requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null },
  steps: [{ stepId: 'load', status, rowCount: 2, byteCount: 1, error: null }], documents: [], canCancel: false,
});

const api = (more: Partial<Record<keyof Api, unknown>> = {}) => ({
  choices: vi.fn((name: string) => Promise.resolve({ items: LISTS[name] ?? [], loading: false, problem: null })),
  tools: () => Promise.resolve([{ id: 'l', name: 'Countries' }]), versions: () => Promise.resolve([]), dataSources: () => Promise.resolve([]), runs: () => Promise.resolve([]),
  review: () => Promise.resolve({ problems: ['Step load needs a connection'], uses: [], cases: [] }),
  rows: () => Promise.resolve(RESULT), summary: (_r: string, _s: string, by: string[]) => Promise.resolve(by.length ? RESULT : { ...RESULT, rows: [['14']] }), ...more,
});

function provide(value: object, ...providers: Type<unknown>[]): void {
  TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: value }, { provide: TYPING_MS, useValue: 0 }, ...providers] });
}

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); });
});

function find<T extends HTMLElement = HTMLElement>(selector: string, text = '', root: ParentNode = document): T {
  const found = [...root.querySelectorAll<T>(selector)].find((e) => `${e.getAttribute('aria-label') ?? ''} ${e.textContent ?? ''}`.includes(text));
  if (!found) {
    throw new Error(`No ${selector} with "${text}"`);
  }
  return found;
}

async function click(fixture: ComponentFixture<unknown>, selector: string, text = '', root?: ParentNode): Promise<void> {
  find(selector, text, root).click();
  await fixture.whenStable();
}

async function type(fixture: ComponentFixture<unknown>, element: HTMLElement, value: string): Promise<void> {
  (element as HTMLInputElement).value = value;
  element.dispatchEvent(new Event('input'));
  element.dispatchEvent(new Event('change'));
  await fixture.whenStable();
}

describe('ToolState', () => {
  it('narrows choices, fills in rows and drops choices that no longer apply', async () => {
    provide(api(), ToolState);
    const state = TestBed.inject(ToolState);
    state.open({ toolId: 't', version: null, environment: 'LIVE', inputs: INPUTS });
    TestBed.tick();
    await vi.waitFor(() => expect(state.values()['cob']).toBe('2026-12-30'));
    state.set('countries', ['IT', 'JP']);
    state.set('notches', [{ key: 'IT', notch: -2 }]);
    expect(state.values()['notches']).toEqual([{ key: 'IT', notch: -2 }, { key: 'JP', notch: '0' }]);
    state.set('regions', ['Asia']);
    expect(state.values()['countries']).toEqual(['JP']);
    expect(state.values()['notches']).toEqual([{ key: 'JP', notch: '0' }]);
    state.set('cob', '2026-12-25');
    expect(state.missing()).toEqual(['Date']);
  });

  it('leaves a number alone until it is complete, and does not run without it', async () => {
    provide(api(), ToolState);
    const state = TestBed.inject(ToolState);
    state.open({ toolId: 't', version: null, environment: 'LIVE', inputs: [newInput({ name: 'shock', label: 'Shock', type: 'DECIMAL', required: false })] }, { shock: '5' });
    const fixture = TestBed.createComponent(InputField, { bindings: [inputBinding('widget', () => widget('w', 'INPUT', { x: 0, y: 0, w: 3, h: 1 }, { input: 'shock' }))] });
    await fixture.whenStable();
    const box = find<HTMLInputElement>('input[type=number]', '', fixture.nativeElement as HTMLElement);
    expect(box.value).toBe('5');
    const written = vi.spyOn(box, 'value', 'set');
    // A browser says this while the box holds only a minus sign.
    const validity = vi.spyOn(box, 'validity', 'get').mockReturnValue({ badInput: true } as ValidityState);
    box.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(written).not.toHaveBeenCalled();
    expect(state.missing()).toEqual(['Shock']);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('not a number yet');
    validity.mockRestore();
    written.mockRestore();
    await type(fixture, box, '-3');
    expect([state.values()['shock'], state.missing()]).toEqual(['-3', []]);
    state.set('shock', '', true);
    await fixture.whenStable();
    state.reset();
    await fixture.whenStable();
    expect([box.value, state.missing()]).toEqual(['', []]);
  });

  it('says when results come from other choices', async () => {
    const used = { countries: ['JP', 'IT'], notches: [{ key: 'IT', notch: -1 }, { key: 'JP', notch: 0 }], regions: [], cob: '2026-12-29' };
    provide(api({ run: () => Promise.resolve(runDetail('SUCCEEDED', used)) }), ToolState);
    const state = TestBed.inject(ToolState);
    state.open({ toolId: 't', version: null, environment: 'LIVE', inputs: INPUTS }, used);
    TestBed.tick();
    await state.follow('r1');
    await vi.waitFor(() => expect(state.choices(INPUTS[1] as InputSpec).length).toBe(3));
    state.set('countries', ['IT', 'JP']);
    expect(state.outdated()).toBe(false);
    state.set('notches', [{ key: 'IT', notch: -2 }]);
    expect(state.outdated()).toBe(true);
  });
});

describe('ChoicePicker', () => {
  it('searches, selects all that match and keeps the order of the list', async () => {
    const value = signal<string[]>([]);
    const fixture = TestBed.createComponent(ChoicePicker, { bindings: [
      inputBinding('items', () => COUNTRIES), inputBinding('value', value), inputBinding('multiple', () => true), inputBinding('label', () => 'Countries'),
      outputBinding<string[]>('changed', (v) => value.set(v)),
    ] });
    await fixture.whenStable();
    await click(fixture, 'button.field');
    await type(fixture, find('input[type=search]'), 'asia');
    await click(fixture, '.popup button', 'Select shown');
    expect(value()).toEqual(['JP']);
    await type(fixture, find('input[type=search]'), '');
    await click(fixture, '.popup button', 'Select all');
    expect(value()).toEqual(['IT', 'ES', 'JP']);
    expect(find('button.field').textContent).toContain('Italy, Spain, Japan');
    await click(fixture, '.popup button', 'Clear');
    expect(value()).toEqual([]);
    find('.popup').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await fixture.whenStable();
    expect(document.querySelector('.popup')).toBeNull();
  });
});

describe('DatePicker', () => {
  const day = (n: number) => find('.mat-calendar-body-cell', `December ${n}, 2026`);

  it('offers only dates in the list, one at a time or as a range', async () => {
    const value = signal<string[]>(['2026-12-30']);
    const fixture = TestBed.createComponent(DatePicker, { bindings: [
      inputBinding('dates', () => ['2026-12-30', '2026-12-29', '2026-12-28', '2026-12-24']), inputBinding('value', value), inputBinding('multiple', () => true),
      outputBinding<string[]>('changed', (v) => value.set(v)),
    ] });
    await fixture.whenStable();
    await click(fixture, 'button.field');
    const cells = [...document.querySelectorAll('.mat-calendar-body-cell')];
    expect(cells.filter((c) => !c.classList.contains('mat-calendar-body-disabled')).map((c) => c.textContent?.trim())).toEqual(['24', '28', '29', '30']);
    day(28).click();
    await fixture.whenStable();
    expect(value()).toEqual(['2026-12-28', '2026-12-30']);
    await click(fixture, '.popup button', 'Range');
    day(29).click();
    await fixture.whenStable();
    day(24).click();
    await fixture.whenStable();
    expect(value()).toEqual(['2026-12-24', '2026-12-28', '2026-12-29']);
  });

  it('allows any date without a list, across a change of month', async () => {
    const value = signal<string[]>(['2026-12-30']);
    const fixture = TestBed.createComponent(DatePicker, { bindings: [
      inputBinding('value', value), inputBinding('multiple', () => true), outputBinding<string[]>('changed', (v) => value.set(v)),
    ] });
    await fixture.whenStable();
    await click(fixture, 'button.field');
    await click(fixture, '.popup button', 'Range');
    day(30).click();
    await fixture.whenStable();
    await click(fixture, '.mat-calendar-next-button');
    await click(fixture, '.mat-calendar-body-cell', 'January 2, 2027');
    expect(value()).toEqual(['2026-12-30', '2026-12-31', '2027-01-01', '2027-01-02']);
  });
});

describe('TableInput', () => {
  it('sets one row or every row, including rows added later', async () => {
    const rows = signal<TableRow[]>([{ key: 'IT', notch: '0' }, { key: 'ES', notch: '0' }]);
    const fixture = TestBed.createComponent(TableInput, { bindings: [
      inputBinding('spec', () => NOTCHES), inputBinding('rows', rows), outputBinding<TableRow[]>('changed', (r) => rows.set(r)),
    ] });
    await fixture.whenStable();
    await click(fixture, 'button', 'Raise Notches for ES');
    expect(rows()).toEqual([{ key: 'IT', notch: '0' }, { key: 'ES', notch: 1 }]);
    await click(fixture, 'button', 'Same for all');
    await click(fixture, 'button', 'Lower Notches for all');
    await click(fixture, 'button', 'Lower Notches for all');
    expect(find<HTMLButtonElement>('button', 'Lower Notches for all').disabled).toBe(true);
    rows.update((r) => [...r, { key: 'JP', notch: '0' }]);
    await fixture.whenStable();
    expect(rows().map((r) => r['notch'])).toEqual([-2, -2, -2]);
    await click(fixture, 'button', 'One each');
    await click(fixture, 'button', 'Raise Notches for JP');
    expect(rows().map((r) => r['notch'])).toEqual([-2, -2, -1]);
  });
});

describe('charts', () => {
  const grid = (rows: (string | null)[][]): ResultPage => ({ columns: [], rows, total: rows.length });

  it('asks the server for the right groups', () => {
    expect(chartQuery({ kind: 'bar' })).toBeNull();
    expect(chartQuery({ kind: 'bar', x: 'a', y: ['b', 'c'], calculation: 'AVERAGE' })).toEqual({ by: ['a'], measures: ['AVERAGE:b', 'AVERAGE:c'] });
    expect(chartQuery({ kind: 'bar', x: 'a', y: ['b', 'c'], split: 'd' })).toEqual({ by: ['a', 'd'], measures: ['SUM:b'] });
    expect(chartQuery({ kind: 'scatter', x: 'a', y: ['b'], split: 'd' })).toEqual({ by: ['a', 'd', 'b'], measures: ['SUM:b'] });
  });

  it('splits, orders and folds small series together only when they can be added', () => {
    const many = Array.from({ length: 10 }, (_, i) => ['x', `s${i}`, String(i + 1)]);
    const options: WidgetOptions = { kind: 'bar', x: 'a', y: ['v'], split: 's' };
    expect(chartData(grid(many), options).series.at(-1)).toEqual({ name: 'Other', values: [6] });
    expect(chartData(grid(many), options).series.length).toBe(8);
    expect(chartData(grid(many), { ...options, calculation: 'MAX' }).series.map((s) => s.name)).not.toContain('Other');
    expect(chartData(grid([['a', '1'], [null, '-7'], ['c', '3']]), { x: 'a', y: ['v'], order: 'largest' }))
      .toEqual({ categories: ['(blank)', 'c', 'a'], series: [{ name: 'v', values: [-7, 3, 1] }] });
  });

  it('describes every kind of chart', () => {
    const kinds = (['bar', 'line', 'area', 'pie', 'scatter', 'waterfall', 'treemap'] as const).map((kind) =>
      (chartOption(grid([['1', '2', '3'], ['4', '5', '6']]), { kind, x: 'x', y: ['y'], split: kind === 'scatter' ? 's' : undefined, stacked: kind === 'area', horizontal: kind === 'bar' },
        kind === 'line')['series'] as { type: string }[])[0]?.type);
    expect(kinds).toEqual(['bar', 'line', 'line', 'pie', 'scatter', 'candlestick', 'treemap']);
    expect([formatNumber(null), formatNumber('1234.567'), formatNumber('2', 1)]).toEqual(['–', '1,234.57', '2.0']);
  });
});

describe('ToolView', () => {
  const page = { widgets: [
    widget('box', 'PANEL', { x: 0, y: 0, w: 12, h: 9 }, { title: 'Scenario' }),
    ...INPUTS.map((i, n) => widget(`i${n}`, 'INPUT', { x: 0, y: n, w: 3, h: 2 }, { parent: 'box', input: i.name })),
    widget('go', 'RUN', { x: 0, y: 9, w: 3, h: 2 }, { title: 'Go' }),
    widget('tabs', 'TABS', { x: 0, y: 11, w: 12, h: 9 }, { options: { tabs: ['One', 'Two'] } }),
    widget('chart', 'CHART', { x: 0, y: 0, w: 6, h: 8 }, { parent: 'tabs', step: 'load', title: 'Loss', options: { kind: 'bar', x: 'country', y: ['loss'] } }),
    widget('total', 'FIGURE', { x: 6, y: 0, w: 3, h: 2 }, { parent: 'tabs', step: 'load', options: { column: 'loss', prefix: '£' } }),
    widget('rows', 'GRID', { x: 0, y: 0, w: 6, h: 8 }, { parent: 'tabs', tab: 1, step: 'load' }),
  ] };
  const form: ToolForm = {
    tool: { id: 't', name: 'Stress', description: '', liveVersion: 1, kind: 'TOOL' }, version: 1, environment: 'LIVE', inputs: INPUTS, steps: ['load'], documents: [], page, values: null,
  };

  it('runs in place and shows charts, figures and rows', async () => {
    const startRun = vi.fn().mockResolvedValue({ id: 'r1' });
    provide(api({ startRun, run: () => Promise.resolve(runDetail('SUCCEEDED', { cob: '2026-12-30' })) }));
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => form)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.textContent).toContain('Results appear here after a run');
    await click(fixture, 'button', 'Go', root);
    expect(startRun).toHaveBeenCalledWith('t', null, { cob: '2026-12-30', countries: [], regions: [], notches: [] }, false, null, false);
    await vi.waitFor(() => expect(root.querySelector('app-chart svg')).not.toBeNull());
    expect(find('app-figure', '', root).textContent).toContain('£14');
    await click(fixture, 'button', 'Show table', root);
    expect(find('app-chart table', '', root).textContent).toContain('ES');
    await click(fixture, '[role=tab]', 'Two', root);
    expect(root.querySelector('app-result-grid')).not.toBeNull();
    expect(root.textContent).not.toContain('different choices');
    await click(fixture, 'button.field', 'Date', root);
    await click(fixture, '.mat-calendar-body-cell', 'December 28, 2026');
    expect(root.textContent).toContain('different choices');
  });

  it('says that people can leave while a run goes on', async () => {
    provide(api({ startRun: () => Promise.resolve({ id: 'r1' }), run: () => Promise.resolve(runDetail('RUNNING')) }));
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => form)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.textContent).not.toContain('You can leave this page');
    await click(fixture, 'button', 'Go', root);
    expect(root.textContent).toContain('You can leave this page. The run carries on, and its results will be under Runs.');
  });

  it('explains a refused run and does not repeat runs of replaced versions', async () => {
    provide(api({ startRun: () => Promise.reject(new Error('refused')) }));
    const closed = signal(false);
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => form), inputBinding('closed', closed)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    await click(fixture, 'button', 'Go', root);
    expect(root.textContent).toContain('refused');
    closed.set(true);
    await fixture.whenStable();
    expect(find<HTMLButtonElement>('button', 'Go', root).disabled).toBe(true);
  });

  it('has a field for each type of input', async () => {
    provide(api());
    const inputs = [newInput({ name: 'text' }), newInput({ name: 'many', multiple: true }), newInput({ name: 'yes', type: 'BOOLEAN' }),
      newInput({ name: 'level', type: 'INTEGER', min: 0, max: 9 }), newInput({ name: 'one', list: 'Countries' })];
    const widgets = inputs.map((i, n) => widget(i.name, 'INPUT', { x: 0, y: n, w: 3, h: 2 }, { input: i.name, options: i.name === 'level' ? { display: 'slider' } : {} }));
    const fixture = TestBed.createComponent(ToolView, { bindings: [
      inputBinding('form', () => ({ ...form, inputs, page: { widgets: [...widgets, widget('go', 'RUN', { x: 0, y: 9, w: 3, h: 2 })] } }))] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    for (const [name, value] of [['text', 'hello'], ['many', 'a, b,'], ['yes', 'true'], ['level', '4']] as const) {
      await type(fixture, find('input, select', name, root), value);
    }
    expect(root.textContent).toContain('Choose one first');
  });
});

describe('design', () => {
  const steps: Definition['steps'] = [{ id: 'load', name: null, type: 'SQL', connection: 'sales', code: 'SELECT 1', format: null, dependsOn: [] }];
  const palette = (label: string) => {
    const item = PALETTE.flatMap((g) => g.items).find((i) => i.label === label);
    if (!item) {
      throw new Error(label);
    }
    return item;
  };

  it('adds, places, renames, removes and undoes', () => {
    TestBed.configureTestingModule({ providers: [DesignState] });
    const design = TestBed.inject(DesignState);
    design.open({ schemaVersion: 1, inputs: [], steps });
    const start = design.widgets().length;
    design.add(palette('Section'), { parent: null, tab: 0 });
    design.add(palette('Dropdown, several choices'), design.spaceForNew());
    design.add(palette('Notch table'), design.spaceForNew(), { x: 0, y: 0 });
    expect(design.inputs().map((i) => [i.name, i.parent])).toEqual([['choices', null], ['notches', 'choices']]);
    const panel = design.widgets().find((w) => w.type === 'PANEL') as Widget;
    const [choice] = design.widgets().filter((w) => w.input === 'choices');
    expect(choice).toMatchObject({ parent: panel.id, y: 6 });
    expect(panel.h).toBe(9);
    design.place(panel.id, { x: 0, y: 0, w: 12, h: 9 }, { parent: panel.id, tab: 0 });
    expect(design.widgets().find((w) => w.id === panel.id)?.parent).toBeNull();
    design.renameInput('choices', 'countries');
    expect(design.inputs()[1]?.parent).toBe('countries');
    design.remove(panel.id);
    expect([design.widgets().length, design.inputs().length]).toEqual([start, 0]);
    design.undo();
    expect(design.inputs().length).toBe(2);
    design.redo();
    expect(design.inputs().length).toBe(0);
    expect(design.canRedo()).toBe(false);
  });

  it('undoes typing in one box as one change', () => {
    TestBed.configureTestingModule({ providers: [DesignState] });
    const design = TestBed.inject(DesignState);
    design.open({ schemaVersion: 1, inputs: [], steps });
    const id = design.widgets()[0]?.id ?? '';
    for (const title of ['R', 'Ru', 'Run']) {
      design.update(id, (w) => (w.title = title), 'title');
    }
    design.undo();
    expect([design.widgets()[0]?.title === 'Run', design.canUndo()]).toEqual([false, false]);
  });

  it('pushes covered items down', () => {
    const box = { x: 0, w: 6, h: 2 };
    const settled = settle([widget('a', 'TEXT', { ...box, y: 0 }), widget('b', 'TEXT', { ...box, y: 1 }), widget('c', 'TEXT', { ...box, y: 3 })], 'a');
    expect(settled.map((w) => w.y)).toEqual([0, 2, 4]);
  });

  async function openDesigner(stage: Version['stage'], more: object = {}) {
    const definition: Definition = { schemaVersion: 1, inputs: [], steps };
    const saveDraft = vi.fn().mockResolvedValue({ revision: 2, problems: ['Step load needs a connection'] });
    provide(api({
      tool: () => Promise.resolve({ id: 't', name: 'Stress', description: '', liveVersion: null, kind: 'TOOL' }), saveDraft,
      version: () => Promise.resolve({ version: 1, stage, revision: 1, definition }), runs: () => Promise.resolve([runDetail('SUCCEEDED').run]),
      run: () => Promise.resolve(runDetail('SUCCEEDED')), ...more,
    }));
    const fixture = TestBed.createComponent(Designer, { bindings: [inputBinding('id', () => 't'), inputBinding('version', () => '1')] });
    document.body.append(fixture.nativeElement as HTMLElement);
    await fixture.whenStable();
    return { fixture, root: fixture.nativeElement as HTMLElement, saveDraft };
  }

  it('edits every kind of item and saves', async () => {
    const { fixture, root, saveDraft } = await openDesigner('DRAFT');
    const setting = (label: string) => {
      const found = [...root.querySelectorAll('app-settings label')].find((l) => l.textContent?.trim().startsWith(label))?.querySelector<HTMLInputElement>('input, select, textarea');
      if (!found) {
        throw new Error(`No setting ${label}`);
      }
      return found;
    };
    const check = async (label: string) => { setting(label).click(); await fixture.whenStable(); };
    await click(fixture, 'aside .item', 'Dropdown, several choices', root);
    await type(fixture, setting('Label'), 'Countries');
    await type(fixture, setting('Name in the data'), 'not a name');
    expect(setting('Name in the data').value).toBe('choices');
    await type(fixture, setting('Name in the data'), 'countries');
    await type(fixture, setting('Choices from'), 'Countries');
    await type(fixture, setting('Starts with'), 'ALL');
    await click(fixture, 'aside .item', 'Notch table', root);
    await click(fixture, 'app-settings button', 'Add column', root);
    await type(fixture, setting('Lowest'), '-5');
    await click(fixture, 'aside .item', 'Bar chart', root);
    await type(fixture, setting('Across'), 'country');
    await type(fixture, setting('Value'), 'loss');
    await check('Horizontal bars');
    await click(fixture, 'aside .item', 'Headline figure', root);
    await type(fixture, setting('Column'), 'loss');
    await type(fixture, setting('Decimals'), '1');
    await click(fixture, 'aside .item', 'Tabs', root);
    await click(fixture, 'app-settings button', 'Add a tab', root);
    for (const [i, name] of ['A', 'B', 'C'].entries()) {
      await type(fixture, find<HTMLInputElement>(`[aria-label="Name of tab ${i + 1}"]`, '', root), name);
    }
    expect(find('.dock', '', root).textContent).toContain('"countries": ');
    await click(fixture, 'app-page-header button', 'Save', root);
    const saved = saveDraft.mock.calls[0]?.[2] as Definition;
    expect(saved.inputs[0]).toMatchObject({ name: 'countries', label: 'Countries', list: 'Countries', initial: 'ALL', required: false });
    expect(saved.inputs[1]).toMatchObject({ name: 'notches', parent: 'countries', columns: [{ name: 'notch', min: -5 }, { name: 'column2' }] });
    const options = Object.fromEntries((saved.page?.widgets ?? []).map((w) => [w.type, w.options]));
    expect(options).toMatchObject({ CHART: { x: 'country', y: ['loss'], horizontal: true }, FIGURE: { column: 'loss', decimals: 1 }, TABS: { tabs: ['A', 'B', 'C'] } });
    await click(fixture, '.dock [role=tab]', 'Checks', root);
    expect(root.textContent).toContain('needs a connection');
    await click(fixture, 'mat-button-toggle button', 'Try it', root);
    expect(root.querySelector('app-page-view')).not.toBeNull();
    expect(fixture.componentInstance.canLeave()).toBe(true);
    root.remove();
  });

  it('moves items with the pointer and the keyboard', async () => {
    const { fixture, root } = await openDesigner('DRAFT');
    const design = fixture.debugElement.injector.get(DesignState);
    const canvas = find('app-canvas', '', root);
    Object.defineProperty(canvas, 'clientWidth', { value: 1192 });
    document.elementsFromPoint = () => [canvas];
    const pointer = (target: EventTarget, name: string, x: number, y: number) => target.dispatchEvent(new MouseEvent(name, { clientX: x, clientY: y, button: 0, bubbles: true }));
    const drag = async (from: HTMLElement, x: number, y: number) => {
      pointer(from, 'pointerdown', 0, 0);
      pointer(document, 'pointermove', x, y);
      pointer(document, 'pointerup', x, y);
      await fixture.whenStable();
    };
    await drag(find('aside .item', 'Section', root), 20, 20 + 48 * 30);
    const panel = () => design.widgets().find((w) => w.type === 'PANEL');
    expect(panel()).toMatchObject({ x: 0, y: 30, w: 12 });
    const element = () => find(`[data-widget="${panel()?.id}"]`, '', root);
    await drag(find('.handle', '', element()), 592, 48 * 7);
    expect(panel()).toMatchObject({ w: 6, h: 7 });
    await drag(element(), 300, 48 * 32);
    expect(panel()).toMatchObject({ x: 3, y: 32 });
    const key = async (name: string, shiftKey = false) => { element().dispatchEvent(new KeyboardEvent('keydown', { key: name, shiftKey, bubbles: true })); await fixture.whenStable(); };
    await key('ArrowRight');
    await key('ArrowUp', true);
    expect(panel()).toMatchObject({ x: 4, h: 6 });
    pointer(element(), 'pointerdown', 0, 0);
    pointer(document, 'pointermove', 500, 0);
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(panel()).toMatchObject({ x: 4 });
    await key('Delete');
    expect(panel()).toBeUndefined();
    globalThis.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }));
    expect(panel()).toBeDefined();
    globalThis.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, shiftKey: true }));
    expect(panel()).toBeUndefined();
    root.remove();
  });

  it('only shows a version that is not a draft', async () => {
    const { root } = await openDesigner('LIVE');
    expect(root.textContent).toContain('read only');
    expect(root.querySelector('.fixed')?.textContent).toContain('Version 1 is in production, so it cannot be changed.');
    expect(root.querySelector('app-canvas .handle')).toBeNull();
    root.remove();
  });
});

describe('shared lists', () => {
  it('reads typed or pasted values', () => {
    expect(parseItems('IT, Italy, Europe\n\nJP\nGB\tBritain, Great\tEurope')).toEqual([
      { value: 'IT', label: 'Italy', group: 'Europe' }, { value: 'JP', label: null, group: null }, { value: 'GB', label: 'Britain, Great', group: 'Europe' },
    ]);
    const items: ListItem[] = [{ value: 'a', label: null, group: 'g' }, { value: 'b', label: 'x, y', group: null }];
    expect(parseItems(formatItems(items))).toEqual(items);
  });

  it('saves typed values without steps', async () => {
    const saveDraft = vi.fn().mockResolvedValue({ revision: 2, problems: [] });
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [], list: { items: [], valueColumn: null, labelColumn: null, groupColumn: null, refreshHours: null } };
    provide(api({
      tool: () => Promise.resolve({ id: 'l', name: 'Countries', description: '', liveVersion: null, kind: 'LIST' }), saveDraft,
      versions: () => Promise.resolve([{ version: 1, stage: 'DRAFT', author: 'a', createdAt: '', promotedBy: null, promotedAt: null }]),
      version: () => Promise.resolve({ version: 1, stage: 'DRAFT', revision: 1, definition }),
    }));
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 'l')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.textContent).not.toContain('Open the workbench');
    await type(fixture, find('textarea', '', root), 'IT, Italy');
    await click(fixture, 'button', 'Save', root);
    expect(saveDraft.mock.calls[0]?.[2]).toMatchObject({ steps: [], list: { items: [{ value: 'IT', label: 'Italy', group: null }] } });
    await click(fixture, 'button', 'Get them from a query', root);
    expect(root.textContent).toContain('Value column');
  });
});
