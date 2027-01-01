// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse } from '@angular/common/http';
import { inputBinding, Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Api } from './core/api';
import { Definition, Stage, Version } from './core/models';
import { Designer } from './pages/designer';
import { ToolAdmin } from './pages/tool-admin';

const LIST: Definition = { schemaVersion: 1, inputs: [], steps: [], list: { items: [{ value: 'IT', label: 'Italy', group: null }], valueColumn: null, labelColumn: null, groupColumn: null, refreshHours: null } };
const TOOL: Definition = {
  schemaVersion: 1, inputs: [{ name: 'n', label: 'Number', type: 'INTEGER' } as Definition['inputs'][number]], steps: [],
  page: { widgets: [{ id: 'text', type: 'TEXT', parent: null, tab: 0, x: 0, y: 0, w: 4, h: 1, input: null, step: null, title: 'Mine', options: {} }] },
};
const conflict = () => new HttpErrorResponse({ status: 409, error: { detail: 'Someone else changed this version after you opened it' } });

/** A server with one version, which checks revisions as the real one does. */
function server(kind: 'TOOL' | 'LIST', definition: Definition) {
  const stored: Version = { version: 1, stage: 'DRAFT', revision: 1, definition };
  const waiting: (() => void)[] = [];
  const state = {
    stored, slow: false,
    answer: () => waiting.shift()?.(),
    waiting,
    saveDraft: vi.fn(async (_: string, version: Version, mine: Definition) => {
      if (state.slow) {
        await new Promise<void>((done) => waiting.push(done));
      }
      if (version.version === stored.version && (stored.stage !== 'DRAFT' || stored.revision !== version.revision)) {
        throw conflict();
      }
      if (version.version === stored.version) {
        Object.assign(stored, { revision: stored.revision + 1, definition: mine });
      }
      return { revision: version.revision + 1, problems: [] };
    }),
    newDraft: vi.fn(() => Promise.resolve({ version: 2, stage: 'DRAFT' as Stage, revision: 1, definition })),
    /** Someone else saves, or moves the version on. */
    others: (change: Partial<Version>) => Object.assign(stored, { revision: stored.revision + 1 }, change),
  };
  const tool = { id: 't', kind, name: 'Countries of risk', description: '', liveVersion: null };
  TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {
    tool: () => Promise.resolve(tool), tools: () => Promise.resolve([]), versions: () => Promise.resolve([{ version: 1, stage: stored.stage }]), version: () => Promise.resolve({ ...stored }),
    saveDraft: state.saveDraft, newDraft: state.newDraft, dataSources: () => Promise.resolve([]), review: () => Promise.resolve({ problems: [], uses: [], cases: [] }),
    choices: () => Promise.resolve({ items: [], loading: false, problem: null }), waitingRuns: () => Promise.resolve([]), runs: () => Promise.resolve([{ id: 'r', status: 'SUCCEEDED' }]),
    run: () => Promise.resolve({ run: { id: 'r', status: 'SUCCEEDED', inputs: '{}' }, steps: [], mine: false, canBePrivate: false, unseen: false }),
  } }] });
  return state;
}

async function open<T>(type: Type<T>): Promise<{ fixture: ComponentFixture<T>; root: HTMLElement; press: (text: string) => Promise<void>; enter: (selector: string, text: string) => Promise<void> }> {
  const fixture = TestBed.createComponent(type, { bindings: [inputBinding('id', () => 't'), ...(type === (Designer as unknown) ? [inputBinding('version', () => '1')] : [])] });
  const root = fixture.nativeElement as HTMLElement;
  await fixture.whenStable();
  return {
    fixture, root,
    press: async (text) => {
      const button = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(text));
      expect(button, text).toBeTruthy();
      button?.click();
      await fixture.whenStable();
    },
    enter: async (selector, text) => {
      const box = root.querySelector<HTMLTextAreaElement>(selector);
      expect(box, selector).toBeTruthy();
      if (box) {
        box.value = text;
        box.dispatchEvent(new Event('change'));
      }
      await fixture.whenStable();
    },
  };
}

const notice = (root: HTMLElement) => root.querySelector('app-save-conflict')?.textContent ?? '';

describe('saving in the workbench', () => {
  /** The tool's only text is changed through the same state that the settings use. */
  async function bench() {
    const there = server('TOOL', TOOL);
    const page = await open(Designer);
    const { design } = page.fixture.componentInstance as unknown as { design: { update: (id: string, edit: (w: { title: string }) => void) => void; undo: () => void; widgets: () => { title: string | null }[] } };
    const title = async (text: string) => {
      design.update('text', (w) => (w.title = text));
      await page.fixture.whenStable();
    };
    const save = () => {
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 's', ctrlKey: true }));
    };
    const saved = () => there.stored.definition.page?.widgets[0]?.title;
    return { ...page, there, design, title, save, saved };
  }

  it('saves one after the other, so that quick saves are no conflict', async () => {
    const { fixture, root, there, title, save, saved } = await bench();
    there.slow = true;
    await title('First');
    save();
    await vi.waitFor(() => expect(there.waiting.length).toBe(1));
    await title('Second');
    save();
    save();
    await fixture.whenStable();
    expect([there.saveDraft.mock.calls.length, root.textContent?.includes('saving…')]).toEqual([1, true]);
    there.answer();
    await vi.waitFor(() => expect(there.waiting.length).toBe(1));
    there.answer();
    await vi.waitFor(() => expect(saved()).toBe('Second'));
    await fixture.whenStable();
    expect(there.saveDraft.mock.calls.map((c) => c[1].revision)).toEqual([1, 2]);
    expect([notice(root), root.textContent?.includes('Version 1, saved')]).toEqual(['', true]);
  });

  it('keeps what was made here when someone else was first', async () => {
    const { fixture, root, press, there, design, title, save, saved } = await bench();
    await title('Mine');
    await title('Mine, better');
    there.others({ definition: { ...TOOL, steps: [] } });
    save();
    await vi.waitFor(() => expect(notice(root)).toContain('changed by someone else'));

    const files: Blob[] = [];
    vi.spyOn(URL, 'createObjectURL').mockImplementation((file) => { files.push(file as Blob); return 'blob:x'; });
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    await press('Download mine');
    const file = JSON.parse(await (files[0] as Blob).text()) as { format: string; items: { id: string; kind: string; definition: Definition }[] };
    expect([file.format, file.items[0]?.id, file.items[0]?.kind, file.items[0]?.definition.page?.widgets[0]?.title]).toEqual(['explorer-desktop', 't', 'TOOL', 'Mine, better']);

    const asked = vi.spyOn(window, 'confirm').mockReturnValue(false);
    await press('Replace theirs with mine');
    expect([asked.mock.calls.length, saved()]).toEqual([1, 'Mine']);
    asked.mockReturnValue(true);
    await press('Replace theirs with mine');
    await vi.waitFor(() => expect(saved()).toBe('Mine, better'));
    await fixture.whenStable();
    expect(notice(root)).toBe('');
    // Undoing something that was saved is a change too.
    design.undo();
    design.undo();
    asked.mockReturnValue(false);
    expect(fixture.componentInstance.canLeave()).toBe(false);
  });

  it('loads what someone else made', async () => {
    const { fixture, root, press, there, design, title, save, saved } = await bench();
    await title('Mine, better');
    there.others({ definition: { ...TOOL, page: { widgets: (TOOL.page?.widgets ?? []).map((w) => ({ ...w, title: 'Theirs' })) } } });
    save();
    await vi.waitFor(() => expect(notice(root)).toContain('Load theirs'));
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    await press('Load theirs');
    expect([notice(root), design.widgets()[0]?.title, fixture.componentInstance.canLeave()]).toEqual(['', 'Theirs', true]);
    await title('Both');
    save();
    await vi.waitFor(() => expect(saved()).toBe('Both'));
  });

  it('saves in a new version when this one has moved on', async () => {
    const { root, press, there, title, save } = await bench();
    const go = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    await title('Mine, better');
    there.others({ stage: 'SANDBOX' });
    save();
    await vi.waitFor(() => expect(notice(root)).toContain('was moved to test'));
    await press('Save mine as a new version');
    await vi.waitFor(() => expect(go).toHaveBeenCalledWith(['/tools', 't', 'design', 2]));
    expect(there.saveDraft.mock.lastCall?.slice(1)).toMatchObject([{ version: 2, revision: 1 }, { page: { widgets: [{ title: 'Mine, better' }] } }]);
  });

  it('shows the last output, however long the tool takes to load', async () => {
    server('TOOL', TOOL);
    const api = TestBed.inject(Api);
    const { version } = api;
    let arrive: () => void = () => undefined;
    const late = new Promise<void>((done) => (arrive = done));
    api.version = async (id, number) => { await late; return version(id, number); };
    const run = vi.spyOn(api, 'run');
    const { fixture } = await open(Designer);
    expect(run).not.toHaveBeenCalled();
    arrive();
    await vi.waitFor(() => expect((fixture.componentInstance as unknown as { state: { run: () => { run: { id: string } } | undefined } }).state.run()?.run.id).toBe('r'));
  });
});

describe('saving a shared list', () => {
  it('knows about changes that are made while it saves', async () => {
    const there = server('LIST', LIST);
    const { fixture, root, press, enter } = await open(ToolAdmin);
    there.slow = true;
    await enter('textarea', 'FR, France');
    await press('Save');
    expect([...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Save')?.disabled).toBe(true);
    await enter('textarea', 'FR, France\nES, Spain');
    there.answer();
    await vi.waitFor(() => expect(there.stored.definition.list?.items[0]?.value).toBe('FR'));
    await fixture.whenStable();
    expect([root.textContent?.includes('Not saved'), root.querySelector('textarea')?.value]).toEqual([true, 'FR, France\nES, Spain']);
    const asked = vi.spyOn(window, 'confirm').mockReturnValue(false);
    expect([fixture.componentInstance.canLeave(), asked.mock.calls.length]).toEqual([false, 1]);
    there.slow = false;
    await press('Save');
    expect([there.stored.definition.list?.items.length, root.textContent?.includes('Not saved')]).toEqual([2, false]);
  });

  it('offers the same ways out of a conflict', async () => {
    const there = server('LIST', LIST);
    const { root, press, enter } = await open(ToolAdmin);
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    await enter('textarea', 'FR, France');
    there.others({ definition: { ...LIST, list: LIST.list && { ...LIST.list, items: [{ value: 'PT', label: 'Portugal', group: null }] } } });
    await press('Save');
    expect(notice(root)).toContain('changed by someone else');
    expect(root.querySelector('textarea')?.value).toBe('FR, France');
    await press('Replace theirs with mine');
    expect([notice(root), there.stored.definition.list?.items[0]?.value]).toEqual(['', 'FR']);

    await enter('textarea', 'DE, Germany');
    there.others({ definition: LIST });
    await press('Save');
    await press('Load theirs');
    expect([notice(root), root.querySelector('textarea')?.value, root.textContent?.includes('Not saved')]).toEqual(['', 'IT, Italy', false]);
  });
});
