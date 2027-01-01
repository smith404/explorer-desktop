// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatSnackBar } from '@angular/material/snack-bar';
import { provideRouter, Router } from '@angular/router';
import { Subject } from 'rxjs';
import { Api } from './core/api';
import { Filter, ResultPage, Run, RunDetail, ToolForm, Widget, WidgetOptions } from './core/models';
import { Notices } from './core/notices';
import { Session } from './core/session';
import { newInput } from './designer/palette';
import { chartData, chartOption } from './tool-ui/chart-options';
import { widget } from './tool-ui/standard-page';
import { ToolState } from './tool-ui/tool-state';
import { ToolView } from './tool-ui/tool-view';

const run = (id: string, status: string, minute = 1): Run => ({
  id, toolId: 't', toolName: `Stress ${id}`, version: 1, environment: 'LIVE', status, inputs: '{}', requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00', startedAt: null,
  finishedAt: status === 'RUNNING' ? null : `2026-01-31T10:0${minute}:00`,
});
const detail: RunDetail = { run: run('r', 'SUCCEEDED'), steps: [{ stepId: 'a', status: 'SUCCEEDED', rowCount: 3, byteCount: 1, error: null }], documents: [], canCancel: false, unseen: true };
const page = (rows: ResultPage['rows'], ignored: string[] = []): ResultPage => ({
  columns: [{ name: 'country', type: 'STRING' }, { name: 'loss', type: 'DOUBLE' }], rows, total: rows.length, ignored,
});

function result(id: string, type: Widget['type'], options: WidgetOptions): Widget {
  return { ...widget(id, type, { x: 0, y: 0, w: 6, h: 4 }), step: 'a', options };
}

function button(root: HTMLElement, text: string): HTMLButtonElement {
  const found = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text);
  if (!found) {
    throw new Error(`No button "${text}"`);
  }
  return found;
}

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); });
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('clicking results', () => {
  async function open(widgets: Widget[]) {
    const summary = vi.fn((_r: string, _s: string, by: string[], _m: string[], filters: Filter[] = []) =>
      Promise.resolve(by.length ? page([['IT', 5], ['ES', 9], [null, 1]]) : page([[14]], filters.length ? ['country'] : [])));
    const rows = vi.fn().mockResolvedValue(page([['IT', 5], [null, 1]], ['other']));
    const startRun = vi.fn().mockResolvedValue({ id: 'r' });
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {
      summary, rows, startRun, run: () => Promise.resolve(detail), markSeen: () => Promise.resolve(), waitingRuns: () => Promise.resolve([]) } }] });
    const form: ToolForm = {
      tool: { id: 't', name: 'T', description: '', liveVersion: 1, kind: 'TOOL' }, version: 1, environment: 'LIVE', steps: ['a'], documents: [], values: null, page: { widgets },
      inputs: [newInput({ name: 'countries', multiple: true, required: false }), newInput({ name: 'top', type: 'INTEGER', required: false })],
    };
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => form), inputBinding('run', () => 'r')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    const state = fixture.debugElement.injector.get(ToolState);
    await vi.waitFor(() => expect(state.run()).toBeTruthy());
    await fixture.whenStable();
    const click = async (text: string, ctrlKey = false) => {
      button(root, text).dispatchEvent(new MouseEvent('click', { ctrlKey, bubbles: true }));
      await fixture.whenStable();
    };
    return { root, state, summary, rows, startRun, click };
  }

  it('filters the other results, adds, and clears', async () => {
    const chart = result('chart', 'CHART', { kind: 'bar', x: 'country', y: ['loss'], click: 'filter' });
    const { root, state, summary, rows, click } = await open([chart, result('sum', 'FIGURE', { column: 'loss' }), result('grid', 'GRID', { click: 'filter', clickColumn: 'country' })]);
    expect(root.textContent).not.toContain('Showing only');
    await click('Show table');
    await click('IT');
    expect(state.selections()).toEqual([{ from: 'chart', column: 'country', values: ['IT'] }]);
    expect(summary.mock.lastCall?.slice(2)).toEqual([[], ['SUM:loss'], [{ column: 'country', values: ['IT'] }]]);
    expect(rows.mock.lastCall?.[2]).toMatchObject({ offset: 0, filters: [{ column: 'country', values: ['IT'] }] });
    expect(root.querySelector('app-figure')?.textContent).toContain('Not filtered by country');
    expect(root.querySelector('app-result-grid')?.textContent).toContain('Not filtered by other');
    expect(root.querySelector('app-chart [aria-pressed="true"]')?.textContent).toBe('IT');
    await click('(blank)', true);
    expect(state.selections()[0]?.values).toEqual(['IT', null]);
    await click('IT', true);
    expect(root.querySelector('app-filter-bar')?.textContent).toContain('country: (blank)');

    [...root.querySelectorAll<HTMLElement>('app-result-grid .pick')][0]?.click();
    await vi.waitFor(() => expect(state.selections().map((s) => s.from)).toEqual(['chart', 'grid']));
    await vi.waitFor(() => expect(summary.mock.calls.some((c) => c[2].length && c[4]?.[0]?.values[0] === 'IT')).toBe(true));
    (root.querySelector('[aria-label="Stop filtering by country"]') as HTMLElement).click();
    expect(state.selections().map((s) => s.from)).toEqual(['grid']);
    state.pick(chart, { picked: [{ column: 'country', value: 'ES' }, { column: 'loss', value: '9' }], add: false });
    expect(state.selected('chart')).toHaveLength(2);
    state.pick(chart, { picked: [{ column: 'country', value: 'ES' }, { column: 'loss', value: '9' }], add: false });
    expect(state.selected('chart')).toEqual([]);
    TestBed.tick();
    await click('Show everything');
    expect(state.selections()).toEqual([]);
  });

  it('fills in an input and runs again', async () => {
    const { state, startRun, click } = await open([result('grid', 'GRID', { click: 'input', clickColumn: 'country', clickInput: 'countries', clickRun: true })]);
    await click('(blank)');
    expect(startRun).not.toHaveBeenCalled();
    await click('IT');
    expect(state.values()['countries']).toEqual(['IT']);
    await vi.waitFor(() => expect(startRun).toHaveBeenCalledWith('t', null, expect.objectContaining({ countries: ['IT'] }), false, null, false));
    const chart = result('chart', 'CHART', { click: 'input', clickInput: 'countries' });
    state.pick(chart, { picked: [{ column: 'country', value: 'ES' }], add: true });
    expect(state.values()['countries']).toEqual(['IT', 'ES']);
    state.pick(result('chart', 'CHART', { click: 'input', clickInput: 'top' }), { picked: [{ column: 'loss', value: '9' }], add: true });
    expect(state.values()['top']).toBe('9');
    state.pick(result('chart', 'CHART', {}), { picked: [{ column: 'loss', value: '9' }], add: false });
    expect(state.selections()).toEqual([]);
  });

  it('keeps colours when a filter removes groups, and dims what was not clicked', () => {
    const names = Array.from({ length: 10 }, (_, i) => `s${i}`);
    const whole = page(names.map((n, i) => ['x', n, 100 - i]));
    const options: WidgetOptions = { kind: 'bar', x: 'country', split: 'kind', y: ['loss'] };
    expect(chartData(page([['x', 's9', 1], ['x', 's2', 500]]), options, whole).series.map((s) => `${s.name} ${s.values[0]}`))
      .toEqual(['s0 null', 's1 null', 's2 500', 's3 null', 's4 null', 's5 null', 's6 null', 'Other 1']);

    const three = page([['IT', 5], ['ES', 9], ['FR', 2]]);
    const pie = chartOption(page([['FR', 2]]), { kind: 'pie', x: 'country', y: ['loss'] }, false, three) as { series: { data: { name: string; itemStyle: { color: string } }[] }[] };
    expect(pie.series[0]?.data.map((d) => [d.name, d.itemStyle.color])).toEqual([['FR', '#00b894']]);
    const drawn = (kind: 'bar' | 'line') => (chartOption(three, { kind, x: 'country', y: ['loss'] }, false, three, [{ column: 'country', values: ['ES'] }]) as { series: { data: unknown[] }[] }).series[0]?.data;
    expect(drawn('bar')).toEqual([{ value: 5, itemStyle: { opacity: 0.3 } }, { value: 9, itemStyle: { opacity: 1 } }, { value: 2, itemStyle: { opacity: 0.3 } }]);
    expect(drawn('line')).toEqual([{ value: 5, symbolSize: 6 }, { value: 9, symbolSize: 12 }, { value: 2, symbolSize: 6 }]);
  });
});

describe('notices', () => {
  function setUp(...answers: Run[][]) {
    const action = new Subject<void>();
    const open = vi.fn((message: string, label: string) => (message && label ? { onAction: () => action } : null));
    const waitingRuns = vi.fn();
    answers.forEach((a) => waitingRuns.mockResolvedValueOnce(a));
    waitingRuns.mockResolvedValue(answers.at(-1));
    const markSeen = vi.fn().mockResolvedValue(undefined);
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: { waitingRuns, markSeen } }, { provide: MatSnackBar, useValue: { open } }] });
    TestBed.inject(Session).seesResults.set(true);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const home = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    return { action, open, waitingRuns, markSeen, navigate, home, notices: TestBed.inject(Notices) };
  }

  it('tells people about runs that end while they are elsewhere', async () => {
    const { notices, open, action, navigate, home } = setUp([run('a', 'RUNNING'), run('old', 'SUCCEEDED')], [run('a', 'SUCCEEDED', 2), run('old', 'SUCCEEDED')],
      [run('older', 'SUCCEEDED', 0)], [run('b', 'FAILED', 3)], [run('c', 'FAILED', 4), run('d', 'SUCCEEDED', 5)]);
    await notices.refresh();
    expect(open).not.toHaveBeenCalled();
    await notices.refresh();
    expect(open.mock.lastCall?.slice(0, 2)).toEqual(['Stress a has finished', 'View results']);
    action.next();
    expect(navigate).toHaveBeenCalledWith(['/tools', 't'], { queryParams: { run: 'a' } });
    await notices.refresh();
    expect(open).toHaveBeenCalledTimes(1);
    await notices.refresh();
    expect(open.mock.lastCall?.slice(0, 2)).toEqual(['Stress b failed', 'See why']);
    await notices.refresh();
    expect(open.mock.lastCall?.slice(0, 2)).toEqual(['2 runs have finished', 'View results']);
    action.next();
    expect(home).toHaveBeenCalledWith('/');
  });

  it('checks more often while something runs, and stays quiet about a run on screen', async () => {
    vi.useFakeTimers();
    const { notices, open, waitingRuns } = setUp([run('a', 'RUNNING')], [run('a', 'SUCCEEDED')]);
    notices.watching.add('a');
    await notices.start();
    await vi.advanceTimersByTimeAsync(10_500);
    expect(waitingRuns).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(30_000);
    expect(waitingRuns).toHaveBeenCalledTimes(2);
    expect(open).not.toHaveBeenCalled();
    vi.useRealTimers();
  });

  it('sends an alert when the window is hidden, and counts the result as seen only on return', async () => {
    const shown: { title: string; onclick?: () => void }[] = [];
    vi.stubGlobal('Notification', class {
      static permission = 'default';
      static requestPermission(): Promise<string> {
        this.permission = 'granted';
        return Promise.resolve('granted');
      }
      onclick?: () => void;
      close = vi.fn();
      constructor(readonly title: string) {
        shown.push(this);
      }
    });
    const hidden = vi.spyOn(document, 'hidden', 'get').mockReturnValue(true);
    vi.spyOn(globalThis, 'focus').mockImplementation(() => undefined);
    const { notices, markSeen, navigate } = setUp([run('a', 'RUNNING')], [run('a', 'FAILED')]);
    expect(notices.canAsk()).toBe(true);
    await notices.ask();
    expect(notices.canAsk()).toBe(false);
    await notices.refresh();
    await notices.refresh();
    expect(shown.map((n) => n.title)).toEqual(['Stress a failed']);
    shown[0]?.onclick?.();
    expect(navigate).toHaveBeenCalledWith(['/runs', 'a']);
    notices.seen('a');
    expect(markSeen).not.toHaveBeenCalled();
    hidden.mockReturnValue(false);
    document.dispatchEvent(new Event('visibilitychange'));
    expect(markSeen).toHaveBeenCalledWith('a');
  });
});
