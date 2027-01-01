// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { inputBinding } from '@angular/core';
import { provideRouter } from '@angular/router';
import { describe, expect, it, vi } from 'vitest';
import { Api } from './core/api';
import { Column, Definition, RunDetail, StepSpec, StepType } from './core/models';
import { arrange, BOX, inRunOrder, needs } from './flow/flow-layout';
import { FlowState } from './flow/flow-state';
import { newBlock, newLayout } from './flow/pdf-blocks';
import { missing, reads } from './flow/step-types';
import { TYPING_MS } from './designer/reviewer';
import { Designer } from './pages/designer';
import { ToolAdmin } from './pages/tool-admin';
import { widget } from './tool-ui/standard-page';
import { reveal } from './tours/tours';

const step = (id: string, dependsOn: string[] = [], type: StepType = 'SCRIPT', code = 'x'): StepSpec =>
  ({ id, name: null, type, connection: type === 'SQL' ? 'sales' : null, code, format: null, dependsOn });

describe('arranging steps', () => {
  const steps = [step('d', ['a', 'c']), step('a'), step('c', ['b']), step('b', ['a'])];

  it('puts each step to the right of what it needs, clear of passing lines', () => {
    const { boxes, lines, width, height } = arrange(steps);
    const at = (id: string) => boxes.find((b) => b.step.id === id) ?? { x: NaN, y: NaN };
    expect(['a', 'b', 'c', 'd'].map((id) => at(id).x)).toEqual([...['a', 'b', 'c', 'd'].map((id) => at(id).x)].sort((x, y) => x - y));
    expect(at('d').x + BOX.width).toBeLessThan(width);
    // The line from a to d passes the column of b in a space of its own.
    const passing = lines.find((l) => l.from === 'a' && l.to === 'd')?.path.match(/L (\d+) (\d+)/);
    const y = Number(passing?.[2]);
    expect(y < at('b').y || y > at('b').y + BOX.height).toBe(true);
    expect(y).toBeLessThan(height);
  });

  it('keeps boxes in a column apart', () => {
    const { boxes } = arrange([step('a'), step('b'), step('c')]);
    const tops = boxes.map((b) => b.y).sort((x, y) => x - y);
    expect(tops.slice(1).every((y, i) => y - (tops[i] ?? 0) >= BOX.height)).toBe(true);
  });

  it('copes with loops and missing steps in saved drafts', () => {
    const loop = [step('a', ['b', 'gone']), step('b', ['a']), step('c', ['c'])];
    expect(arrange(loop).boxes.length).toBe(3);
    expect(needs(loop, 'a', 'c')).toBe(false);
  });

  it('finds an order and what needs what', () => {
    expect(inRunOrder(steps).map((s) => s.id)).toEqual(['a', 'b', 'c', 'd']);
    expect([needs(steps, 'd', 'b'), needs(steps, 'a', 'd')]).toEqual([true, false]);
  });

  it('says what a step still needs', () => {
    expect([missing({ ...step('a', [], 'SQL'), connection: null }), missing(step('a', [], 'SCRIPT', ' ')), missing(step('a'))])
      .toEqual(['Needs a data source', 'Needs a script', '']);
  });
});

describe('editing steps', () => {
  function open(...steps: StepSpec[]): FlowState {
    TestBed.configureTestingModule({ providers: [FlowState] });
    const flow = TestBed.inject(FlowState);
    flow.open({ schemaVersion: 1, inputs: [], steps, page: { widgets: [widget('w', 'GRID', { x: 0, y: 0, w: 1, h: 1 }, { step: 'a' })] } });
    return flow;
  }

  it('refuses links that repeat or make a loop', () => {
    const flow = open(step('a'), step('b', ['a']), step('c', ['b']));
    expect([flow.canConnect('a', 'c'), flow.canConnect('a', 'b'), flow.canConnect('c', 'a'), flow.canConnect('a', 'a')]).toEqual([true, false, false, false]);
    flow.connect('c', 'a');
    expect(flow.unsaved()).toBe(false);
    flow.connect('a', 'c');
    expect(flow.steps().at(-1)?.dependsOn).toEqual(['b', 'a']);
    flow.disconnect('b', 'c');
    flow.undo();
    flow.undo();
    expect(flow.unsaved()).toBe(false);
  });

  it('renames a step everywhere it is used', () => {
    const flow = open(step('a'), step('b', ['a'], 'SCRIPT', `eachRow('a') { emit(x: rows("a").size(), a: 'a') }`), step('c', [], 'SCRIPT', "rows('a')"));
    expect([flow.rename('a', 'b'), flow.rename('a', '1 x'), flow.rename('a', 'trades')]).toEqual([false, false, true]);
    expect(flow.steps().find((s) => s.id === 'b')).toMatchObject({ dependsOn: ['trades'], code: `eachRow('trades') { emit(x: rows("trades").size(), a: 'a') }` });
    expect(flow.steps().find((s) => s.id === 'c')?.code).toBe("rows('a')");
    expect(flow.definition()?.page?.widgets[0]?.step).toBe('trades');
  });

  it('knows which steps a query reads, and renames them there', () => {
    const query = step('q', ['a'], 'SQL', "SELECT a FROM {{ a }} AS a WHERE x = {{ t.a }} {% if a.size > 0 and 'a' == b %}{% endif %}");
    expect([reads(query, 'a'), reads(query, 'q'), reads({ ...query, code: 'SELECT a' }, 'a'), reads(step('f', [], 'STORAGE', '{{ a.day.first }}'), 'a')]).toEqual([true, false, false, true]);
    expect(arrange([step('a'), query, step('w', ['a'], 'SQL', 'SELECT 1')]).lines.map((l) => l.data)).toEqual([true, false]);
    const flow = open(step('a'), query);
    flow.rename('a', 'top');
    expect(flow.steps()[1]?.code).toBe("SELECT a FROM {{ top }} AS a WHERE x = {{ t.a }} {% if top.size > 0 and 'a' == b %}{% endif %}");
  });

  it('lets nothing come after a document', () => {
    const flow = open(step('a'), step('doc', ['a'], 'DOCUMENT', '{{ a.day }}'), step('b'));
    expect([flow.canConnect('doc', 'b'), flow.canConnect('b', 'doc'), reads(step('d', ['a'], 'DOCUMENT'), 'a')]).toEqual([false, true, true]);
    flow.rename('a', 'top');
    expect(flow.steps().find((s) => s.id === 'doc')?.code).toBe('{{ top.day }}');
    expect([missing(step('d', [], 'DOCUMENT')), missing({ ...step('d', [], 'DOCUMENT', ' '), template: { id: 'x', name: 'x' } })]).toEqual(['Needs a template or layout', 'Needs a name']);
  });

  it('starts a PDF from what is known of each step, and follows a new name', () => {
    const columns: Column[] = [{ name: 'day', type: 'DATE' }, { name: 'count', type: 'LONG' }, { name: 'value', type: 'DECIMAL' }];
    expect(newBlock('CHART', 'a', columns).chart).toEqual({ kind: 'LINE', x: 'day', y: ['value'], horizontal: false });
    const layout = { ...newLayout(['a'], { a: columns }), header: '{{ a.day }}' };
    expect(layout.blocks[1]?.columns.map((c) => c.format)).toEqual([null, null, '#,##0.00']);
    const flow = open(step('a'), { ...step('doc', ['a'], 'DOCUMENT', 'Report'), layout: { ...layout, blocks: [...layout.blocks, newBlock('FIGURES', 'a', [])] } });
    flow.rename('a', 'top');
    const renamed = flow.steps().find((s) => s.id === 'doc')?.layout;
    expect([renamed?.header, renamed?.blocks[1]?.step, renamed?.blocks[2]?.figures[0]?.text]).toEqual(['{{ top.day }}', 'top', '{{ top.size }}']);
    flow.setTemplate('doc', { id: 'f', name: 'a.docx' }, []);
    expect(flow.steps().find((s) => s.id === 'doc')).not.toHaveProperty('layout');
  });

  it('starts a new script from the selected step', () => {
    const flow = open(step('a'));
    flow.add('SCRIPT');
    flow.add('SQL');
    expect(flow.steps().map((s) => [s.id, s.dependsOn])).toEqual([['a', []], ['query', []], ['calculation', ['a']]]);
    flow.remove('a');
    expect(flow.steps().map((s) => s.dependsOn)).toEqual([[], []]);
  });
});

const steps = [step('load', [], 'SQL', 'SELECT 1'), step('sum', [], 'SCRIPT', 'emit(a: 1)')];
const run = (status: string, id = 'r'): RunDetail => ({
  run: { id, toolId: 't', toolName: 'T', version: 1, environment: 'SANDBOX', status, inputs: '{}', requestedBy: 'a', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null },
  steps: [{ stepId: 'load', status: 'SUCCEEDED', rowCount: 1234, byteCount: 1, error: null }, { stepId: 'sum', status: 'FAILED', rowCount: null, byteCount: null, error: 'The script failed', errorDetail: 'No such property' }],
  documents: [], canCancel: false,
});

async function click(fixture: ComponentFixture<unknown>, root: HTMLElement, selector: string, text = ''): Promise<void> {
  const found = [...root.querySelectorAll<HTMLElement>(selector)].find((e) => e.textContent?.includes(text));
  if (!found) {
    throw new Error(`No ${selector} with "${text}"`);
  }
  found.click();
  await fixture.whenStable();
}

describe('the steps of a shared list', () => {
  async function openAdmin(stage = 'DRAFT', problems: string[] = []) {
    const saveDraft = vi.fn().mockResolvedValue({ revision: 2, problems });
    const startRun = vi.fn().mockResolvedValue({ id: 'r' });
    const previewQuery = vi.fn().mockResolvedValue({ query: 'SELECT 1 made', problem: null });
    const tool = { id: 't', name: 'T', description: '', liveVersion: null, kind: 'LIST' };
    const full: Definition = { schemaVersion: 1, inputs: [], steps, list: { items: [], valueColumn: 'amount', labelColumn: null, groupColumn: null, refreshHours: null } };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {
      tool: () => Promise.resolve(tool), tools: () => Promise.resolve([]), saveDraft, startRun, previewQuery, ranQuery: () => Promise.resolve({ query: 'SELECT 1 ran', problem: null }), run: () => Promise.resolve(run('FAILED')),
      versions: () => Promise.resolve([{ version: 1, stage, author: 'a', createdAt: '', promotedBy: null, promotedAt: null }]),
      version: () => Promise.resolve({ version: 1, stage, revision: 1, definition: full }),
      dataSources: () => Promise.resolve([{ name: 'sales', type: 'SQLSERVER', description: 'Trades', sandbox: true, live: false, publishedAt: '' }]),
      rows: () => Promise.resolve({ columns: [{ name: 'amount', type: 'DECIMAL' }], rows: [['1.00']], total: 1 }),
    } }] });
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();
    return { fixture, root, saveDraft, startRun, previewQuery };
  }

  it('links steps by dragging, and undoes it', async () => {
    const { fixture, root, saveDraft } = await openAdmin();
    const target = root.querySelector<HTMLElement>('[data-step="sum"]');
    document.elementsFromPoint = () => (target ? [target] : []);
    const drag = async (last: Event) => {
      root.querySelector('[data-step="load"] .port')?.dispatchEvent(new MouseEvent('pointerdown', { clientX: 0, clientY: 0, button: 0, bubbles: true }));
      document.dispatchEvent(new MouseEvent('pointermove', { clientX: 300, clientY: 20 }));
      await fixture.whenStable();
      expect(target?.classList).toContain('target');
      document.dispatchEvent(last);
      await fixture.whenStable();
    };
    await drag(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(root.querySelectorAll('.cut').length).toBe(0);
    await drag(new MouseEvent('pointerup'));
    expect(root.querySelector('.cut')?.getAttribute('aria-label')).toBe('Remove the link from load to sum');
    await click(fixture, root, 'button', 'Save');
    expect((saveDraft.mock.calls[0]?.[2] as Definition).steps[1]?.dependsOn).toEqual(['load']);
    expect(root.textContent).not.toContain('Not saved');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }));
    await fixture.whenStable();
    expect([root.querySelectorAll('.cut').length, root.textContent?.includes('Not saved')]).toEqual([0, true]);
    root.remove();
  });

  it('saves, tests and shows how each step went', async () => {
    const { fixture, root, startRun } = await openAdmin();
    await click(fixture, root, 'button', 'Save and test');
    await vi.waitFor(() => expect(root.querySelector('[data-step="load"]')?.textContent).toContain('1,234 rows'));
    await fixture.whenStable();
    expect(startRun).toHaveBeenCalledWith('t', 1, {}, false, null, false);
    expect(root.querySelector('app-step-settings app-result-grid')?.textContent).toContain('amount');
    await click(fixture, root, 'app-ran-query button');
    expect(root.querySelector('app-ran-query')?.textContent).toContain('SELECT 1 ran');
    await click(fixture, root, '[data-step="sum"] .face');
    expect(root.querySelector('app-step-settings')?.textContent).toContain('No such property');
    await click(fixture, root, 'app-step-settings label', 'load');
    expect(root.querySelector('.columns')?.textContent).toContain('load amount');
    expect(root.textContent).toContain('before your latest changes');
    root.remove();
  });

  it('does not test a draft with problems, and shows the query it would send', async () => {
    const { fixture, root, startRun, previewQuery } = await openAdmin('DRAFT', ['Step sum needs work']);
    await click(fixture, root, 'button', 'Save and test');
    expect([startRun.mock.calls.length, root.textContent?.includes('Step sum needs work')]).toEqual([0, true]);
    const code = root.querySelector<HTMLTextAreaElement>('app-step-settings textarea');
    code?.setSelectionRange(8, 8);
    await click(fixture, root, '.insert button', 'column');
    expect(code?.value).toBe('SELECT 1{{ name | column }}');
    await click(fixture, root, '[role=tab]', 'Preview');
    await vi.waitFor(() => expect(previewQuery.mock.lastCall?.[0]).toMatchObject({ steps: [{ code: 'SELECT 1{{ name | column }}' }, {}] }));
    await fixture.whenStable();
    expect(root.querySelector('app-query-preview')?.textContent).toContain('SELECT 1 made');
    root.remove();
  });

  it('cannot be changed once promoted', async () => {
    const { root } = await openAdmin('SANDBOX');
    expect([root.querySelectorAll('.port, .cut, .add').length, root.querySelector<HTMLTextAreaElement>('app-step-settings textarea')?.readOnly]).toEqual([0, true]);
    root.remove();
  });
});

describe('documents in the workbench', () => {
  async function openBench(definition: Partial<Definition> = {}, finished = run('FAILED'), earlier?: RunDetail) {
    vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); });
    const saveDraft = vi.fn().mockResolvedValue({ revision: 2, problems: [] });
    const startRun = vi.fn().mockResolvedValue({ id: 'r' });
    const full: Definition = { schemaVersion: 1, inputs: [], steps, ...definition };
    const templates = {
      addTemplate: vi.fn().mockResolvedValue({ id: 'f1', format: 'WORD', names: ['load', 'sum', 'gone'] }), starterTemplate: vi.fn().mockResolvedValue(new Blob()),
      templateFields: vi.fn().mockResolvedValue([{ text: 'load.amount', place: '“a”', problem: null }, { text: 'gone', place: '“b”', problem: "uses 'gone', which is not an input or a step" }]),
    };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: TYPING_MS, useValue: 0 }, { provide: Api, useValue: {
      ...templates, tool: () => Promise.resolve({ id: 't', name: 'T', description: '', liveVersion: null, kind: 'TOOL' }), tools: () => Promise.resolve([]), saveDraft, startRun,
      ranQuery: () => Promise.resolve({ query: 'SELECT 1 ran', problem: null }), run: (id: string) => Promise.resolve(id === 'old' ? earlier : finished),
      runs: () => Promise.resolve(earlier ? [{ id: 'bad', status: 'FAILED' }, { id: 'old', status: 'SUCCEEDED' }] : []), document: () => Promise.resolve({ name: 'a.pdf', data: new Blob() }),
      versions: () => Promise.resolve([{ version: 1, stage: 'DRAFT' }]), version: () => Promise.resolve({ version: 1, stage: 'DRAFT', revision: 1, definition: full }),
      review: () => Promise.resolve({ problems: [], uses: [], cases: [] }), waitingRuns: () => Promise.resolve([]),
      dataSources: () => Promise.resolve([{ name: 'sales', type: 'SQLSERVER', description: 'Trades', sandbox: true, live: false, publishedAt: '' }]),
      rows: () => Promise.resolve({ columns: [{ name: 'amount', type: 'DECIMAL' }], rows: [['1.00']], total: 1 }),
    } }] });
    const fixture = TestBed.createComponent(Designer, { bindings: [inputBinding('id', () => 't'), inputBinding('version', () => '1')] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await vi.waitFor(() => expect(root.querySelector('.bench')).toBeTruthy());
    reveal('step-flow');
    await fixture.whenStable();
    expect(root.querySelector('app-step-flow')).toBeTruthy();
    return { fixture, root, saveDraft, startRun, templates };
  }

  it('links a new template to the steps it reads, and shows what does not match', async () => {
    const saved = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:x');
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    const { fixture, root, saveDraft, templates } = await openBench();
    await click(fixture, root, '.add button', 'Document');
    expect(root.querySelector('[data-step="document"]')?.textContent).toContain('Needs a template');
    await click(fixture, root, 'app-document-settings button', 'Word');
    expect([templates.starterTemplate.mock.lastCall?.[0], saved.mock.calls.length]).toEqual(['WORD', 1]);

    const upload = async (name: string) => {
      const box = root.querySelector<HTMLInputElement>('app-document-settings input[type=file]');
      const files = [new File(['x'], name)];
      Object.defineProperty(box, 'files', { configurable: true, value: { length: 1, item: (i: number) => files[i] } });
      box?.dispatchEvent(new Event('change'));
      await fixture.whenStable();
    };
    templates.addTemplate.mockRejectedValueOnce(new Error('It contains macros'));
    await upload('bad.docx');
    expect(root.querySelector('app-document-settings [role=alert]')?.textContent).toContain('It contains macros');
    await upload('Report.docx');
    await vi.waitFor(() => expect(root.querySelector('app-document-settings [role=status]')?.textContent).toContain('1 field needs attention'));
    expect(root.querySelector('app-document-settings tbody')?.textContent).toContain('Uses');
    await click(fixture, root, 'app-page-header button', 'Save');
    expect((saveDraft.mock.calls[0]?.[2] as Definition).steps.find((s) => s.id === 'document')).toMatchObject({ code: 'Report', template: { id: 'f1', name: 'Report.docx' }, dependsOn: ['load', 'sum'] });
    root.remove();
    vi.restoreAllMocks();
  });

  it('designs a PDF, links what it shows, and makes it again without repeating queries', async () => {
    const { fixture, root, saveDraft, startRun } = await openBench();
    await click(fixture, root, '.add button', 'Document');
    await click(fixture, root, 'app-document-settings button', 'Design a PDF here');
    const editor = () => root.querySelector('app-pdf-layout-editor') as HTMLElement;
    const parts = () => [...editor().querySelectorAll('.name')].map((n) => n.textContent?.replace(/\s+/g, ' ').trim());
    expect([parts(), root.querySelector('[data-step="document"]')?.textContent?.includes('PDF')]).toEqual([['Heading Report', 'Table No title, from load'], true]);
    const type = async (selector: string, value: string, event = 'input') => {
      const box = editor().querySelector<HTMLInputElement>(selector);
      if (box) {
        box.value = value;
        box.dispatchEvent(new Event(event));
      }
      await fixture.whenStable();
    };
    await type('.settings input', 'Exposure');
    await click(fixture, root, 'app-pdf-layout-editor .add button', 'Chart');
    await type('.settings select', 'sum', 'change');
    await type('.grow input', 'name', 'change');
    await type('.grow + .grow input', 'a, b', 'change');
    await click(fixture, root, 'app-pdf-layout-editor .add button', 'Key figures');
    await click(fixture, root, '.settings button', 'Add a figure');
    await click(fixture, root, '[aria-label="Remove figure 1"]');
    await click(fixture, root, '[aria-label="Move part 3 up"]');
    await click(fixture, root, '.name', 'Table');
    await click(fixture, root, '.settings button', 'Choose columns');
    await type('[aria-label="Column 1"]', 'amount', 'change');
    await type('[aria-label="Format of amount"]', '#,##0');
    await click(fixture, root, '[aria-label="Total of amount"]');
    await click(fixture, root, 'app-pdf-layout-editor .add button', 'New page');
    await click(fixture, root, '[aria-label="Remove part 5"]');
    await click(fixture, root, 'app-page-header button', 'Run');
    await vi.waitFor(() => expect(startRun).toHaveBeenCalledWith('t', 1, {}, false, null, false));
    const saved = (saveDraft.mock.calls[0]?.[2] as Definition).steps.find((s) => s.id === 'document');
    expect(saved?.dependsOn).toEqual(['load', 'sum']);
    expect(saved?.layout?.blocks.map((b) => [b.type, b.text, b.step])).toEqual([['HEADING', 'Exposure', null], ['FIGURES', null, null], ['CHART', null, 'sum'], ['TABLE', null, 'load']]);
    expect([saved?.layout?.blocks[2]?.chart, saved?.layout?.blocks[3]?.columns]).toEqual([{ kind: 'BAR', x: 'name', y: ['a', 'b'], horizontal: false }, [{ name: 'amount', label: null, format: '#,##0', total: true }]]);
    root.remove();
  });

  it('keeps the columns of an earlier run when a run fails', async () => {
    const failed = run('FAILED');
    failed.steps = failed.steps.map((s) => ({ ...s, status: 'FAILED' }));
    const { fixture, root, saveDraft } = await openBench({}, failed, run('SUCCEEDED', 'old'));
    await click(fixture, root, 'app-page-header button', 'Run');
    await vi.waitFor(() => expect(root.querySelector('[data-step="load"]')?.textContent).toContain('Failed'));
    await click(fixture, root, '#tab-flow');
    await click(fixture, root, '[data-step="load"] .face');
    await click(fixture, root, '.add button', 'Document');
    await click(fixture, root, 'app-document-settings button', 'Design a PDF here');
    await vi.waitFor(() => expect(root.querySelector('app-document-settings')?.textContent).toContain('The columns of load are from an earlier run'));
    await click(fixture, root, 'app-pdf-layout-editor .add button', 'Chart');
    const values = () => [...root.querySelectorAll<HTMLInputElement>('[aria-label="Values"] input')].map((i) => i.checked);
    expect(values()).toEqual([true]);
    await click(fixture, root, '[aria-label="Values"] input');
    expect(values()).toEqual([false]);
    await click(fixture, root, '[aria-label="Values"] input');
    await click(fixture, root, 'app-page-header button', 'Save');
    const saved = (saveDraft.mock.lastCall?.[2] as Definition).steps.find((s) => s.id === 'document');
    expect(saved?.layout?.blocks[1]?.chart?.y).toEqual(['amount']);
    expect(saved?.layout?.blocks[2]?.columns).toEqual([{ name: 'amount', label: null, format: '#,##0.00', total: false }]);
    root.remove();
  });

  it('shows the finished PDF, and offers to make it again', async () => {
    const layout = newLayout(['load'], {});
    const definition = { steps: [...steps, { ...step('sum2', ['load'], 'DOCUMENT', 'Report'), id: 'pdf', layout }] };
    const finished = run('SUCCEEDED');
    finished.steps.push({ stepId: 'pdf', status: 'SUCCEEDED', rowCount: 0, byteCount: 1, error: null } as RunDetail['steps'][number]);
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('about:blank#pdf');
    const { fixture, root, startRun } = await openBench(definition, finished);
    await click(fixture, root, 'app-page-header button', 'Run');
    await vi.waitFor(() => expect(root.querySelector('[data-step="pdf"]')?.textContent).toContain('Succeeded'));
    await click(fixture, root, '[data-step="pdf"] .face');
    await vi.waitFor(() => expect(root.querySelector<HTMLIFrameElement>('app-pdf-preview iframe')?.src).toBe('about:blank#pdf'));
    await click(fixture, root, '.dock button', 'Run again with recent results');
    await vi.waitFor(() => expect(startRun).toHaveBeenLastCalledWith('t', 1, {}, true, null, false));
    startRun.mockClear();
    await click(fixture, root, '#tab-flow');
    await click(fixture, root, 'button', 'Save and make it again');
    await vi.waitFor(() => expect(startRun).toHaveBeenLastCalledWith('t', 1, {}, true, null, false));
    root.remove();
    vi.restoreAllMocks();
  });

});
