// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { provideHttpClient } from '@angular/common/http';
import { inputBinding, Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Api } from './core/api';
import { Definition, LimitResult, Run, RunDetail, Scenario, ScenarioContent, ToolForm } from './core/models';
import { Session } from './core/session';
import { DesignState } from './designer/design-state';
import { LimitsEditor } from './designer/limits-editor';
import { newInput } from './designer/palette';
import { arrange } from './flow/flow-layout';
import { FlowState } from './flow/flow-state';
import { Activity } from './pages/activity';
import { RunPage } from './pages/run';
import { Runs } from './pages/runs';
import { widget } from './tool-ui/standard-page';
import { ToolState } from './tool-ui/tool-state';
import { ToolView } from './tool-ui/tool-view';

const run = (id: string, extra: Partial<Run> = {}): Run => ({
  id, toolId: 't', toolName: `Stress ${id}`, version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{}', requestedBy: 'ann', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null, ...extra,
});
const CAP: LimitResult = { name: 'Cap per country', step: 'loss', outcome: 'BREACHED', limit: 5000, rule: 'AT_MOST', breaches: 1, warnings: 0, worst: [{ group: 'IT', value: '7000' }, { group: 'ES', value: '10' }], problem: null };

function element<T extends Element>(root: Element, selector: string, text = ''): T {
  const found = [...root.querySelectorAll<T>(selector)].find((e) => (e.textContent ?? '').replace(/\s+/g, ' ').trim().startsWith(text));
  if (!found) {
    throw new Error(`No ${selector} "${text}" in ${root.textContent}`);
  }
  return found;
}

function type(root: Element, selector: string, value: string, event = 'input'): void {
  const field = element<HTMLInputElement>(root, selector);
  field.value = value;
  field.dispatchEvent(new Event(event, { bubbles: true }));
}

function signIn(roles: { runs?: boolean; admin?: boolean; editsTools?: boolean }): void {
  const session = TestBed.inject(Session);
  session.name.set('sam');
  session.seesResults.set(true);
  session.runs.set(!!roles.runs);
  session.admin.set(!!roles.admin);
  session.editsTools.set(!!roles.editsTools);
}

function provide(api: object): void {
  TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), { provide: Api, useValue: api }] });
}

async function show<T>(page: Type<T>, inputs: Record<string, unknown> = {}) {
  const fixture = TestBed.createComponent(page, { bindings: Object.entries(inputs).map(([name, value]) => inputBinding(name, () => value)) });
  await fixture.whenStable();
  return { fixture, root: fixture.nativeElement as HTMLElement };
}

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); }));
afterEach(() => vi.unstubAllGlobals());

describe('a run and its limits', () => {
  const detail: RunDetail = { run: run('r', { outcome: 'BREACHED', scenario: 'Severe' }), documents: [], canCancel: false, limits: [CAP], canDecide: true, steps: [{ stepId: 'loss', status: 'SUCCEEDED', rowCount: 0, byteCount: 1, error: null }] };

  it('shows what is past a limit, and lets another person decide', async () => {
    const writeNote = vi.fn().mockResolvedValue(undefined);
    const load = vi.fn().mockResolvedValue(detail);
    provide({ run: load, writeNote, notes: () => Promise.resolve([{ kind: 'SENT_BACK', body: 'Check Italy', author: 'kim', writtenAt: '2026-01-31T11:00:00' }]), rows: () => Promise.resolve({ columns: [], rows: [], total: 0 }), markSeen: () => Promise.resolve() });
    signIn({ runs: true });
    const { fixture, root } = await show(RunPage, { id: 'r' });
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toMatch(/Limit breached.*scenario Severe.*Cap per country.*at most 5,000, 1 past it.*IT7,000 past the limit.*ES10.*Sent back.*kim.*Check Italy/);
    expect(text).not.toContain('ES10 past');
    expect(element<HTMLButtonElement>(root, 'button', 'Send back').disabled).toBe(true);
    type(root, 'textarea', ' Agreed ');
    await fixture.whenStable();
    element<HTMLButtonElement>(root, 'button', 'Sign off').click();
    await fixture.whenStable();
    expect(writeNote).toHaveBeenCalledWith('r', 'SIGNED_OFF', 'Agreed');
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('can be found in the list of runs', async () => {
    provide({ runs: () => Promise.resolve([run('a', { outcome: 'BREACHED', scenario: 'Severe' }), run('b', { decision: 'SIGNED_OFF' }), run('c', { status: 'FAILED' })]) });
    const { fixture, root } = await show(Runs);
    const rows = () => [...root.querySelectorAll('tbody tr a')].map((a) => a.textContent);
    expect(rows()).toHaveLength(3);
    const page = fixture.componentInstance as unknown as { review: { set(v: string): void }; text: { set(v: string): void } };
    page.review.set('open');
    await fixture.whenStable();
    expect(rows()).toEqual(['Stress a']);
    page.review.set('SIGNED_OFF');
    await fixture.whenStable();
    expect(rows()).toEqual(['Stress b']);
    page.review.set('');
    page.text.set('severe');
    await fixture.whenStable();
    expect(rows()).toEqual(['Stress a']);
  });
});

describe('scenarios', () => {
  const FORM: ToolForm = {
    tool: { id: 't', name: 'Stress', description: '', liveVersion: 1, kind: 'TOOL' }, version: 1, environment: 'LIVE', steps: ['loss'], documents: [], values: null, page: null,
    inputs: [newInput({ name: 'day', label: 'Date', list: 'Days', initial: 'LATEST' }), newInput({ name: 'shift', label: 'Shift', type: 'INTEGER', defaultValue: '0' }), newInput({ name: 'note', label: 'Note', required: false })],
  };
  const scenario = (id: string, extra: Partial<Scenario> = {}): Scenario => ({ id, toolId: 't', name: id, inputs: { shift: '3' }, owner: 'sam', shared: false, schedule: null, nextRunAt: null, lastProblem: null, mine: true, canChange: true, ...extra });

  async function open(stored: Scenario[], first?: string) {
    const api = {
      scenarios: vi.fn(() => Promise.resolve([...stored])), startRun: vi.fn().mockResolvedValue({ id: 'r' }), deleteScenario: vi.fn().mockResolvedValue(undefined), changeScenario: vi.fn().mockResolvedValue(undefined),
      createScenario: vi.fn((_: string, content: ScenarioContent) => { stored.push(scenario('new', content)); return Promise.resolve({ id: 'new' }); }),
      choices: () => Promise.resolve({ items: ['2026-01-30', '2026-02-27'].map((value) => ({ value, label: value, group: null })), loading: false, problem: null }),
      run: () => Promise.resolve({ run: run('r'), steps: [], documents: [], canCancel: false }), markSeen: () => Promise.resolve(), waitingRuns: () => Promise.resolve([]), rows: () => Promise.resolve({ columns: [], rows: [], total: 0 }),
    };
    provide(api);
    signIn({ runs: true });
    const { fixture, root } = await show(ToolView, { form: FORM, scenarios: true, scenario: first });
    const state = fixture.debugElement.injector.get(ToolState);
    await vi.waitFor(() => expect(state.values()['day']).toBe('2026-02-27'));
    await fixture.whenStable();
    return { api, fixture, root, state };
  }

  it('stores only what was changed, so that the latest date stays the latest', async () => {
    const { api, fixture, root, state } = await open([]);
    expect(state.changes()).toEqual({});
    state.set('shift', '5');
    await fixture.whenStable();
    element<HTMLButtonElement>(root, 'app-scenario-bar button', 'Save these choices').click();
    await fixture.whenStable();
    expect(element(root, 'form').textContent).toContain('Keeps your choices for Shift.');
    type(root, 'form input[type=text]', 'Severe');
    const repeat = [...root.querySelectorAll<HTMLInputElement>('form input[type=checkbox]')][1];
    repeat?.click();
    await fixture.whenStable();
    expect(root.querySelectorAll('fieldset input:checked')).toHaveLength(5);
    element<HTMLButtonElement>(root, 'form button', 'Save').click();
    await fixture.whenStable();
    expect(api.createScenario).toHaveBeenCalledWith('t', expect.objectContaining({ name: 'Severe', inputs: { shift: '5' }, shared: false, schedule: expect.objectContaining({ time: '06:00' }) }));
    await vi.waitFor(() => expect(root.querySelector<HTMLSelectElement>('app-scenario-bar select')?.value).toBe('new'));

    await state.start();
    expect(api.startRun).toHaveBeenLastCalledWith('t', null, expect.objectContaining({ day: '2026-02-27', shift: '5' }), false, 'Severe', false);
    state.set('note', 'other');
    await state.start();
    expect(api.startRun.mock.lastCall?.[4]).toBeNull();
  });

  it('opens one from a link, and puts back what it does not mention', async () => {
    const { fixture, root, state } = await open([scenario('mild'), scenario('odd', { inputs: { note: 'x', gone: '1' }, owner: 'kim', shared: true, mine: false, canChange: false })], 'mild');
    await vi.waitFor(() => expect(state.values()).toMatchObject({ day: '2026-02-27', shift: '3' }));
    expect([...root.querySelectorAll('optgroup')].map((g) => g.label)).toEqual(['Mine', 'Shared']);
    type(root, 'app-scenario-bar select', 'odd', 'change');
    await fixture.whenStable();
    expect(state.values()).toMatchObject({ day: '2026-02-27', shift: '0', note: 'x' });
    expect(element(root, 'app-scenario-bar').textContent).not.toContain('Edit');
    state.set('note', 'y');
    await fixture.whenStable();
    expect(element(root, 'app-scenario-bar').textContent).toContain('Changed.');
  });

  it('asks before it deletes one', async () => {
    const { api, fixture, root } = await open([scenario('mild', { nextRunAt: '2026-02-27T05:00:00', lastProblem: 'Choose Date' })], 'mild');
    expect(element(root, 'app-scenario-bar').textContent).toMatch(/Runs next.*for sam.*Choose Date/);
    element<HTMLButtonElement>(root, 'button', 'Edit').click();
    await fixture.whenStable();
    element<HTMLButtonElement>(root, 'button', 'Delete').click();
    await fixture.whenStable();
    expect(api.deleteScenario).not.toHaveBeenCalled();
    element<HTMLButtonElement>(root, 'button', 'Yes, delete it').click();
    await fixture.whenStable();
    expect(api.deleteScenario).toHaveBeenCalledWith('mild');
  });
});

describe('activity', () => {
  const api = () => ({
    usage: vi.fn().mockResolvedValue([{ id: 't', name: 'Stress', runs: 4, people: 2, failed: 1, minutes: 32.25, breached: 3, lastRunAt: null }]),
    activity: vi.fn().mockResolvedValue([{ id: 1, occurredAt: '2026-01-31T10:00:00', actorId: 'id-1', actor: 'kim', action: 'PROMOTED_LIVE', subject: '=Stress', detail: 'Version "2"', runId: null }]),
  });

  it('shows admins who did what, and tool admins only how tools are used', async () => {
    const calls = api();
    provide(calls);
    signIn({ editsTools: true });
    const first = await show(Activity);
    expect((first.root.textContent ?? '').replace(/\s+/g, ' ')).toMatch(/Stress ?4 ?2 ?1 ?3 ?32\.3 ?Not used/);
    expect(first.root.textContent).not.toContain('Who did what');
    TestBed.inject(Session).admin.set(true);
    await first.fixture.whenStable();
    element<HTMLButtonElement>(first.root, '[role=tab]', 'Who did what').click();
    await first.fixture.whenStable();
    expect(first.root.textContent).toContain('Put in production');
    const saved: Blob[] = [];
    URL.createObjectURL = vi.fn((b: Blob) => { saved.push(b); return 'blob:x'; });
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    element<HTMLButtonElement>(first.root, 'button', 'Save as CSV').click();
    expect(await saved[0]?.text()).toContain(`"Put in production","'=Stress","Version ""2""","","id-1"`);
  });
});

describe('designing limits', () => {
  const DEFINITION: Definition = { schemaVersion: 1, inputs: [], steps: ['a', 'b'].map((id) => ({ id, name: null, type: 'SQL', connection: 'c', code: '', format: null, dependsOn: [] })), page: { widgets: [] } };

  it('adds, changes and removes them, and undoes each', async () => {
    TestBed.configureTestingModule({ providers: [DesignState, { provide: Api, useValue: { rows: () => Promise.resolve({ columns: [{ name: 'country', type: 'STRING' }], rows: [], total: 0 }) } }] });
    const design = TestBed.inject(DesignState);
    design.open(DEFINITION);
    const { fixture, root } = await show(LimitsEditor, { runId: 'r' });
    element<HTMLButtonElement>(root, 'button', 'Add a limit').click();
    await fixture.whenStable();
    type(root, 'fieldset input[type=text]', 'Cap');
    type(root, 'fieldset input[type=number]', '5000', 'change');
    await fixture.whenStable();
    expect(design.definition()?.limits).toEqual([{ name: 'Cap', step: 'b', by: null, calculation: 'SUM', column: '', rule: 'AT_MOST', limit: 5000, warning: null }]);
    expect(root.querySelector('datalist option')?.getAttribute('value')).toBe('country');
    element<HTMLButtonElement>(root, 'button', 'Remove').click();
    expect(design.definition()?.limits).toEqual([]);
    design.undo();
    expect(design.definition()?.limits?.[0]?.name).toBe('Cap');
  });

  it('follows a step that is renamed', () => {
    const flow = new FlowState();
    flow.open({ ...DEFINITION, limits: [{ name: 'Cap', step: 'a', by: null, calculation: 'SUM', column: 'x', rule: 'AT_MOST', limit: 1, warning: null }] });
    flow.rename('a', 'losses');
    expect(flow.definition()?.limits?.[0]?.step).toBe('losses');
  });

  it('draws a page that has results but no steps yet', () => {
    const picture = arrange([], { fields: [], uses: [], shown: [widget('g', 'GRID', { x: 0, y: 0, w: 6, h: 4 })] });
    expect(picture.height).toBeGreaterThan(0);
    expect(picture.width).toBeGreaterThan(0);
  });
});
