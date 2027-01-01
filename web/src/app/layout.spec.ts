// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Api } from './core/api';
import { ResultPage, Widget, WidgetOptions } from './core/models';
import { advise } from './designer/advice';
import { arrangePage, ARRANGEMENTS, INPUT_SECTION, PAGE_TABS } from './designer/arrange-page';
import { DesignState } from './designer/design-state';
import { Outline } from './designer/outline';
import { newInput, PALETTE } from './designer/palette';
import { chartOption, matrix } from './tool-ui/chart-options';
import { fold, isInput, isOutput } from './tool-ui/layout';
import { widget } from './tool-ui/standard-page';
import { ToolView } from './tool-ui/tool-view';

const field = (name: string, x: number, y: number, h = 2) => widget(name, 'INPUT', { x, y, w: 3, h }, { input: name });
const PAGE: Widget[] = [
  widget('title', 'TEXT', { x: 0, y: 0, w: 12, h: 1 }, { options: { text: 'Stress' } }),
  widget('loss', 'CHART', { x: 0, y: 1, w: 6, h: 8 }), widget('share', 'CHART', { x: 6, y: 1, w: 6, h: 8 }),
  field('day', 0, 9), field('country', 3, 9), field('notches', 6, 9, 6), field('level', 9, 9), field('word', 0, 11),
  widget('run', 'RUN', { x: 0, y: 15, w: 12, h: 2 }), widget('reset', 'RESET', { x: 0, y: 17, w: 2, h: 1 }),
  widget('box', 'PANEL', { x: 0, y: 18, w: 12, h: 9 }, { title: 'Details' }), widget('rows', 'GRID', { x: 0, y: 0, w: 12, h: 8 }, { parent: 'box' }),
];

function overlapping(widgets: Widget[]): string[] {
  return widgets.flatMap((a, i) => widgets.slice(i + 1).filter((b) => a.parent === b.parent && a.tab === b.tab
    && a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h).map((b) => `${a.id}/${b.id}`));
}

const wrong = (widgets: Widget[]) => [
  ...overlapping(widgets), ...widgets.filter((w) => w.x < 0 || w.x + w.w > 12 || w.y < 0 || w.w < 1).map((w) => `${w.id} is outside`),
  ...widgets.filter((w) => w.parent && !widgets.some((p) => p.id === w.parent && p.h > w.y + w.h)).map((w) => `${w.id} does not fit`),
];

function designOf(widgets: Widget[]): DesignState {
  const design = new DesignState();
  design.open({ schemaVersion: 1, inputs: widgets.filter((w) => w.input).map((w) => newInput({ name: w.input ?? '' })), steps: [], page: { widgets } });
  return design;
}

const item = (label: string) => {
  const found = PALETTE.flatMap((g) => g.items).find((i) => i.label === label);
  if (!found) {
    throw new Error(label);
  }
  return found;
};

describe('arranging a page', () => {
  it('keeps input and output apart in every way, and can go from any to any other', () => {
    for (const first of ARRANGEMENTS) {
      for (const then of ARRANGEMENTS) {
        const page = arrangePage(arrangePage(PAGE, first.id), then.id);
        expect(wrong(page), `${first.id} then ${then.id}`).toEqual([]);
        expect(PAGE.every((w) => page.some((p) => p.id === w.id))).toBe(true);
        expect(page.find((w) => w.id === 'rows')?.parent).toBe('box');
        expect(page.find((w) => w.id === 'title')).toMatchObject({ x: 0, y: 0, parent: null });
        const space = (w: Widget) => `${w.parent}/${w.tab}`;
        const chosen = new Set(page.filter((w) => w.type === 'INPUT').map(space));
        const shown = page.filter((w) => w.type === 'CHART');
        expect(chosen.size).toBe(1);
        if (then.id === 'above') {
          expect(Math.max(...page.filter((w) => isInput(w)).map((w) => w.y + w.h))).toBeLessThanOrEqual(Math.min(...shown.map((w) => w.y)));
        } else {
          expect(shown.some((w) => chosen.has(space(w)))).toBe(false);
        }
      }
    }
  });

  it('copes with a page that has only one kind, or nothing', () => {
    for (const how of ARRANGEMENTS) {
      expect(arrangePage([], how.id).filter((w) => !['PANEL', 'TABS'].includes(w.type))).toEqual([]);
      expect(wrong(arrangePage(PAGE.filter((w) => !isInput(w)), how.id))).toEqual([]);
      expect(wrong(arrangePage(PAGE.filter((w) => !isOutput(w) && w.id !== 'box'), how.id))).toEqual([]);
    }
  });

  it('adds input beside input and output beside output', () => {
    const design = designOf(PAGE);
    design.arrange('beside');
    design.selectedId.set('loss');
    design.add(item('Slider'), design.spaceFor(item('Slider')));
    expect(design.selected()).toMatchObject({ parent: INPUT_SECTION, w: 12 });
    design.add(item('Line chart'), design.spaceFor(item('Line chart')));
    expect(design.selected()?.parent).toBeNull();
    design.arrange('tabs');
    design.selectedId.set(null);
    design.add(item('Heatmap'), design.spaceFor(item('Heatmap')));
    expect(design.selected()).toMatchObject({ parent: PAGE_TABS, tab: 1 });
    design.add(item('Date range'), design.spaceFor(item('Date range')));
    expect(design.widgets().filter((w) => ['from_date', 'to_date'].includes(w.input ?? '')).map((w) => w.tab)).toEqual([0, 0]);
    expect(wrong(design.widgets())).toEqual([]);
  });

  it('keeps a Reset button with the input', () => {
    const design = designOf([field('day', 0, 0), widget('run', 'RUN', { x: 0, y: 2, w: 12, h: 2 }), widget('rows', 'GRID', { x: 0, y: 4, w: 12, h: 8 })]);
    design.add(item('Reset button'), design.spaceFor(item('Reset button')));
    expect(design.widgets().map((w) => [w.type, w.y])).toEqual([['INPUT', 0], ['RUN', 2], ['GRID', 5], ['RESET', 4]]);
  });

  it('notices when input comes after output', () => {
    const steps = [{ id: 'load', name: null, type: 'SQL' as const, connection: 'sales', code: 'SELECT 1', format: null, dependsOn: [] }];
    const look = (widgets: Widget[]) => advise({ definition: { schemaVersion: 1, inputs: [newInput({ name: 'day', label: 'Day' })], steps, page: { widgets } }, review: { problems: [], uses: [], cases: [] }, trials: [], lists: {} })
      .find((f) => f.text.includes('are mixed'));
    const page = [field('day', 0, 9), widget('loss', 'CHART', { x: 0, y: 0, w: 12, h: 8 }, { step: 'load' })];
    const design = designOf(page);
    look(page)?.fix?.apply(design);
    expect(design.widgets().find((w) => w.id === 'day')?.y).toBe(0);
    expect(look(design.widgets())).toBeUndefined();
    design.arrange('beside');
    expect(look(design.widgets())).toBeUndefined();
  });
});

describe('sections and tabs', () => {
  it('moves items in and out, and keeps their size on the page', () => {
    const design = designOf([field('day', 0, 0), widget('half', 'PANEL', { x: 6, y: 0, w: 6, h: 4 })]);
    design.moveInto('day', { parent: 'half', tab: 0 });
    expect(design.selected()).toMatchObject({ id: 'day', parent: 'half', x: 0, y: 0, w: 6 });
    design.moveInto('day', { parent: null, tab: 0 });
    expect(design.selected()).toMatchObject({ parent: null, w: 3 });
    design.moveInto('half', { parent: 'half', tab: 0 });
    expect(design.widgets().find((w) => w.id === 'half')?.parent).toBeNull();
    design.wrap('day');
    expect(design.widgets().find((w) => w.id === 'day')).toMatchObject({ parent: 'section', w: 12 });
    expect(wrong(design.widgets())).toEqual([]);
  });

  it('adds, moves and removes tabs without losing or covering what is on them', () => {
    const at = (id: string, tab: number, y: number) => widget(id, 'FIGURE', { x: 0, y, w: 12, h: 3 }, { parent: 'tabs', tab });
    const design = designOf([widget('tabs', 'TABS', { x: 0, y: 0, w: 12, h: 8 }, { options: { tabs: ['A', 'B', 'C'] } }), at('a1', 0, 0), at('a2', 0, 3), at('b', 1, 0), at('c', 2, 0)]);
    const tabs = () => Object.fromEntries(design.widgets().filter((w) => w.parent).map((w) => [w.id, w.tab]));
    design.setTabs('tabs', ['C', 'A', 'B'], [2, 0, 1]);
    expect(tabs()).toEqual({ a1: 1, a2: 1, b: 2, c: 0 });
    design.undo();
    design.tabs.set({ tabs: 2 });
    design.setTabs('tabs', ['B', 'C'], [1, 2]);
    expect(tabs()).toEqual({ a1: 0, a2: 0, b: 0, c: 1 });
    expect(wrong(design.widgets())).toEqual([]);
    expect(design.tabs()).toEqual({ tabs: 1 });
    design.undo();
    design.setTabs('tabs', ['A', 'B'], [0, 1]);
    expect(tabs()).toEqual({ a1: 0, a2: 0, b: 1, c: 1 });
    expect(wrong(design.widgets())).toEqual([]);
  });

  it('closes the gap below a folded section, but not beside something taller', () => {
    const page = [widget('a', 'PANEL', { x: 0, y: 0, w: 6, h: 5 }), widget('b', 'GRID', { x: 6, y: 0, w: 6, h: 3 }), widget('c', 'GRID', { x: 0, y: 5, w: 12, h: 4 })];
    expect(fold(page, new Set(['a'])).map((w) => [w.y, w.h])).toEqual([[0, 1], [0, 3], [3, 4]]);
    expect(fold(page, new Set())).toBe(page);
  });

  it('lists the page with input and output marked', async () => {
    const design = designOf(PAGE);
    design.arrange('tabs');
    TestBed.configureTestingModule({ providers: [{ provide: DesignState, useValue: design }] });
    const fixture = TestBed.createComponent(Outline);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect([...root.querySelectorAll('.tab')].map((t) => t.textContent)).toEqual(['Tab: Your choices', 'Tab: Results']);
    expect([root.querySelectorAll('.input').length, root.querySelectorAll('.output').length]).toEqual([7, 3]);
    [...root.querySelectorAll('button')].find((b) => b.textContent.startsWith('Details'))?.click();
    expect([design.selectedId(), design.tabs()[PAGE_TABS]]).toEqual(['box', 1]);
  });
});

describe('tables and charts of groups', () => {
  const grid = (rows: (string | null)[][]): ResultPage => ({ columns: [], rows, total: rows.length });

  it('makes a table from groups, with totals only where they make sense', () => {
    const rows = grid([['IT', 'Q10', '1'], ['IT', 'Q9', '2'], ['ES', 'Q9', '-5'], [null, 'Q10', null]]);
    const options: WidgetOptions = { kind: 'pivot', x: 'country', split: 'quarter', y: ['loss'], order: 'largest' };
    expect(matrix(rows, options)).toEqual({
      columns: ['Q9', 'Q10'], largest: 5, totals: [-3, 1],
      rows: [{ name: 'ES', cells: [-5, null], total: -5 }, { name: 'IT', cells: [2, 1], total: 3 }, { name: '(blank)', cells: [null, null], total: 0 }],
    });
    expect(matrix(rows, { ...options, calculation: 'AVERAGE' })).toMatchObject({ totals: null, rows: [{ total: null }, { total: null }, { total: null }] });
    expect(matrix(grid([['IT', '1', '2']]), { x: 'country', y: ['a', 'b'] })).toMatchObject({ columns: ['a', 'b'], rows: [{ cells: [1, 2], total: null }] });
  });

  it('adds up changes in a waterfall and leaves negative areas out of a treemap', () => {
    const rows = grid([['a', '5'], ['b', '-8'], ['c', '1']]);
    const steps = (chartOption(rows, { kind: 'waterfall', x: 'x', y: ['y'] }, false)['series'] as { data: { value: number[]; change: number }[] }[])[0]?.data ?? [];
    expect(steps.map((s) => s.value)).toEqual([[0, 5, 0, 5], [5, -3, -3, 5], [-3, -2, -3, -2], [0, -2, -2, 0]]);
    expect(steps.map((s) => s.change)).toEqual([5, -8, 1, -2]);
    const areas = chartOption(rows, { kind: 'treemap', x: 'x', y: ['y'] }, false)['series'] as { data: { name: string }[] }[];
    expect(areas[0]?.data.map((d) => d.name)).toEqual(['a', 'c']);
    const grouped = chartOption(grid([['a', 'g', '1'], ['b', 'h', '-1']]), { kind: 'treemap', x: 'x', split: 's', y: ['y'] }, true)['series'] as { data: { name: string; children: unknown[] }[] }[];
    expect(grouped[0]?.data.map((d) => [d.name, d.children.length])).toEqual([['g', 1]]);
  });
});

describe('new page items for people who use a tool', () => {
  const inputs = [
    newInput({ name: 'on', type: 'BOOLEAN', defaultValue: 'false' }), newInput({ name: 'count', type: 'INTEGER', defaultValue: '2', min: 1, max: 3 }),
    newInput({ name: 'ids', multiple: true, required: false }), newInput({ name: 'size', list: 'Sizes', required: false }),
  ];
  const looks: WidgetOptions['display'][] = ['switch', 'stepper', 'area', 'segments'];
  const page = { widgets: [
    widget('chosen', 'PANEL', { x: 0, y: 0, w: 12, h: 9 }, { title: 'Your choices', options: { folds: true } }),
    ...inputs.map((i, n) => widget(i.name, 'INPUT', { x: 0, y: n * 2, w: 6, h: 2 }, { parent: 'chosen', input: i.name, options: { display: looks[n] } })),
    widget('go', 'RUN', { x: 0, y: 9, w: 6, h: 2 }, { title: 'Go' }), widget('reset', 'RESET', { x: 6, y: 9, w: 2, h: 1 }),
    widget('line', 'TEXT', { x: 0, y: 11, w: 12, h: 1 }, { options: { look: 'line' } }), widget('care', 'TEXT', { x: 0, y: 12, w: 12, h: 1 }, { options: { look: 'warning', text: 'Careful' } }),
    widget('tabs', 'TABS', { x: 0, y: 13, w: 12, h: 9 }, { options: { tabs: ['About', 'Results'] } }), widget('about', 'TEXT', { x: 0, y: 0, w: 12, h: 1 }, { parent: 'tabs', options: { text: 'About' } }),
    widget('table', 'CHART', { x: 0, y: 0, w: 6, h: 8 }, { parent: 'tabs', tab: 1, step: 'load', options: { kind: 'heatmap', x: 'country', split: 'year', y: ['loss'], click: 'filter' } }),
    widget('limit', 'FIGURE', { x: 6, y: 0, w: 6, h: 4 }, { parent: 'tabs', tab: 1, step: 'load', options: { column: 'loss', low: 0, high: 10, alert: 8 } }),
  ] };
  const settled = async (fixture: ComponentFixture<unknown>) => { await fixture.whenStable(); await new Promise((r) => setTimeout(r, 5)); await fixture.whenStable(); };

  it('fills in, resets, folds, runs, opens the results and filters', async () => {
    vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); });
    const summary = vi.fn((_run: string, _step: string, by: string[]) => Promise.resolve<ResultPage>({ columns: [], total: 2, rows: by.length ? [['IT', '2026', '3'], ['ES', '2026', '6']] : [['9']] }));
    const startRun = vi.fn().mockResolvedValue({ id: 'r1' });
    TestBed.configureTestingModule({ providers: [{ provide: Api, useValue: {
      summary, startRun, choices: () => Promise.resolve({ items: ['S', 'M'].map((value) => ({ value, label: null, group: null })), loading: false, problem: null }),
      run: () => Promise.resolve({ run: { id: 'r1', status: 'SUCCEEDED', inputs: '{}' }, steps: [{ stepId: 'load', status: 'SUCCEEDED' }], canCancel: false }),
    } }] });
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => ({
      tool: { id: 't', name: 'New', description: '', liveVersion: 1, kind: 'TOOL' }, version: 1, environment: 'LIVE', inputs, steps: ['load'], documents: [], page, values: null,
    }))] });
    await settled(fixture);
    const root = fixture.nativeElement as HTMLElement;
    const click = async (selector: string, text = '') => { [...root.querySelectorAll<HTMLElement>(selector)].find((e) => e.textContent.trim().startsWith(text))?.click(); await settled(fixture); };
    await click('[role=switch]');
    await click('[aria-label="More count"]');
    await click('[aria-label="More count"]');
    await click('.segments input');
    const area = root.querySelector('textarea') as HTMLTextAreaElement;
    area.value = '10\n20\t30\n10\n';
    area.dispatchEvent(new Event('change'));
    await settled(fixture);
    await click('button', 'Go');
    expect(startRun.mock.calls[0]?.[2]).toEqual({ on: 'true', count: '3', ids: ['10', '20', '30'], size: 'S' });
    expect(root.querySelector('app-matrix table')?.textContent).toMatch(/IT.*3.*ES.*6/s);
    expect(root.querySelector('[role=meter]')?.getAttribute('aria-valuenow')).toBe('9');
    expect(root.querySelector('app-figure')?.textContent).toContain('Warning: 90% of 10');
    await click('app-matrix button', 'IT');
    expect(summary.mock.lastCall).toEqual(['r1', 'load', [], ['SUM:loss'], [{ column: 'country', values: ['IT'] }]]);
    expect([root.querySelector('hr') !== null, root.querySelector('.alarm')?.textContent]).toEqual([true, '!Careful']);
    await click('button', 'Reset');
    expect([root.querySelector<HTMLInputElement>('[role=switch]')?.checked, root.querySelector<HTMLInputElement>('.stepper input')?.value, area.value]).toEqual([false, '2', '']);
    await click('.fold');
    expect([root.querySelector('.fold')?.getAttribute('aria-expanded'), root.querySelector('[data-tour-id=widget-chosen] app-page-view')?.hasAttribute('hidden')]).toEqual(['false', true]);
  });
});
