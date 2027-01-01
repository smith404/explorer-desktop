// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter, Router } from '@angular/router';
import { Api } from './core/api';
import { Content, Edition, Hit, Run } from './core/models';
import { Session } from './core/session';
import { ContentPage } from './pages/content';
import { ContentEditor } from './pages/content-editor';
import { Contents } from './pages/contents';
import { Help } from './pages/help';
import { Home } from './pages/home';

const run = (id: string, status: string, minutesAgo = 5): Run => ({
  id, toolId: 't', toolName: `Stress ${id}`, version: 1, environment: 'LIVE', status, inputs: '{}', requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00',
  startedAt: null, finishedAt: status === 'RUNNING' ? null : new Date(Date.now() - minutesAgo * 60_000).toISOString().replace('Z', ''),
});
const HITS: Hit[] = [
  { kind: 'TOOL', name: 'Rating stress', description: 'Notch ratings', link: '/tools/t' },
  { kind: 'LINK', name: 'DAX reference', description: '', link: 'https://learn.microsoft.com/dax/' },
];

function provide(api: object): void {
  TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), { provide: Api, useValue: api }] });
  TestBed.inject(Session).seesResults.set(true);
}

function button(root: HTMLElement, text: string): HTMLButtonElement {
  const found = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text);
  if (!found) {
    throw new Error(`No button "${text}"`);
  }
  return found;
}

describe('Home', () => {
  it('shows only news of runs until something is searched for', async () => {
    const markSeen = vi.fn().mockResolvedValue(undefined);
    const waitingRuns = vi.fn().mockResolvedValueOnce([run('a', 'SUCCEEDED'), run('b', 'FAILED', 120), run('c', 'RUNNING')]).mockResolvedValue([]);
    provide({ waitingRuns, markSeen });
    const fixture = TestBed.createComponent(Home);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    const links = [...root.querySelectorAll('a.hit')];
    expect(links.map((l) => l.getAttribute('href'))).toEqual(['/tools/t?run=a', '/runs/b', '/tools/t?run=c']);
    expect(links[0]?.textContent).toContain('5 minutes ago');
    expect(links[1]?.textContent).toContain('2 hours ago');
    button(root, 'Clear').click();
    await vi.waitFor(() => expect(waitingRuns).toHaveBeenCalledTimes(2));
    await fixture.whenStable();
    expect(markSeen).toHaveBeenCalledWith();
    expect(root.querySelector('section')).toBeNull();
  });

  it('puts what is typed in the address, and shows results that arrow keys move through', async () => {
    const search = vi.fn().mockResolvedValue(HITS);
    provide({ waitingRuns: () => Promise.resolve([]), search });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const q = signal<string | undefined>(undefined);
    const fixture = TestBed.createComponent(Home, { bindings: [inputBinding('q', q)] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();
    const box = root.querySelector('input') as HTMLInputElement;
    expect(document.activeElement).toBe(box);
    box.value = ' stress ';
    box.dispatchEvent(new Event('input'));
    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith([], { queryParams: { q: 'stress' }, replaceUrl: false }));
    q.set('stress');
    await fixture.whenStable();
    expect(search).toHaveBeenCalledWith('stress');
    const [tool, site] = [...root.querySelectorAll<HTMLAnchorElement>('a.hit')];
    expect([site?.target, site?.rel, site?.textContent?.includes('learn.microsoft.com')]).toEqual(['_blank', 'noopener noreferrer', true]);
    const press = (key: string) => document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
    press('ArrowDown');
    expect(document.activeElement).toBe(tool);
    press('ArrowDown');
    expect(document.activeElement).toBe(site);
    press('ArrowUp');
    press('ArrowUp');
    expect(document.activeElement).toBe(box);
    root.remove();
  });

  it('says when nothing matches', async () => {
    provide({ waitingRuns: () => Promise.resolve([]), search: () => Promise.resolve([]) });
    const fixture = TestBed.createComponent(Home, { bindings: [inputBinding('q', () => 'zzz')] });
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Nothing matches “zzz”');
  });
});

describe('content', () => {
  const content: Content = { title: 'Guide', description: 'About', keywords: '', body: '<h2>Start</h2><img src=x onerror="alert(1)"><script>alert(1)</script><a href="javascript:alert(1)">bad</a>', url: '' };

  it('shows formatted text without anything that could run', async () => {
    provide({ content: () => Promise.resolve({ kind: 'GUIDE', content, publishedAt: '2026-01-31T10:00:00' }) });
    TestBed.inject(Session).editsContent.set(true);
    const fixture = TestBed.createComponent(ContentPage, { bindings: [inputBinding('id', () => 'g')] });
    await fixture.whenStable();
    const text = (fixture.nativeElement as HTMLElement).querySelector('app-formatted-text') as HTMLElement;
    expect(text.querySelector('h2')?.textContent).toBe('Start');
    expect(text.innerHTML).not.toMatch(/onerror|<script|href="javascript/);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Edit');
  });

  it('saves before publishing, and unpublishes', async () => {
    const edition: Edition = { kind: 'GUIDE', version: 1, revision: 1, draft: true, published: false, problems: [], content };
    const saveContent = vi.fn((_: string, e: Edition, c: Content) => Promise.resolve({ ...e, revision: 2, content: c }));
    const publishContent = vi.fn().mockRejectedValueOnce(new Error('Write something')).mockResolvedValue(undefined);
    const unpublishContent = vi.fn().mockResolvedValue(undefined);
    provide({ edition: () => Promise.resolve(edition), saveContent, publishContent, unpublishContent });
    const fixture = TestBed.createComponent(ContentEditor, { bindings: [inputBinding('id', () => 'g')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelector('.ProseMirror h2')?.textContent).toBe('Start');
    expect(root.textContent).toContain('Saved, not published');
    button(root, 'HTML').click();
    await fixture.whenStable();
    const area = root.querySelector('textarea') as HTMLTextAreaElement;
    area.value = '<p><strong>New</strong></p>';
    area.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    button(root, 'Preview').click();
    await fixture.whenStable();
    expect(root.querySelector('app-formatted-text strong')?.textContent).toBe('New');
    expect(root.textContent).toContain('Not saved');
    button(root, 'Publish').click();
    await fixture.whenStable();
    expect(root.textContent).toContain('Write something');
    button(root, 'Publish').click();
    await fixture.whenStable();
    expect(saveContent).toHaveBeenCalledTimes(1);
    expect(publishContent.mock.calls[1]?.[1]).toMatchObject({ revision: 2 });
    expect(fixture.componentInstance.canLeave()).toBe(true);
    button(root, 'Unpublish').click();
    await fixture.whenStable();
    expect(unpublishContent).toHaveBeenCalledWith('g');
    expect(root.textContent).toContain('Not published');
  });

  it('brings back an earlier version, and deletes', async () => {
    const edition: Edition = { kind: 'ARTICLE', version: 2, revision: 1, draft: true, published: false, problems: ['Write something before publishing'], content };
    const deleteContent = vi.fn().mockResolvedValue(undefined);
    provide({
      edition: () => Promise.resolve(edition), contentVersion: () => Promise.resolve({ ...content, title: 'Before' }), deleteContent,
      contentVersions: () => Promise.resolve([{ version: 2, stage: 'DRAFT', author: 'sam', changedAt: '2026-01-31T10:00:00' }, { version: 1, stage: 'RETIRED', author: 'kim', changedAt: '2026-01-30T10:00:00' }]),
    });
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(ContentEditor, { bindings: [inputBinding('id', () => 'g')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelector('.problems')?.textContent).toContain('Write something');
    button(root, 'History').click();
    await fixture.whenStable();
    expect(root.textContent).toContain('Earlier version');
    [...root.querySelectorAll('button')].filter((b) => b.textContent?.trim() === 'Bring it back')[1]?.click();
    await fixture.whenStable();
    expect(root.querySelector('h1')?.textContent).toBe('Before');
    expect(fixture.componentInstance.canLeave()).toBe(true);
    button(root, 'Delete').click();
    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith(['/content']));
    expect(deleteContent).toHaveBeenCalledWith('g');
  });

  it('shows everyone what there is to read', async () => {
    const entry = { description: 'About it', url: null };
    provide({ library: () => Promise.resolve([{ ...entry, id: 'g', kind: 'GUIDE', name: 'Notching' }, { ...entry, id: 'q', kind: 'QUESTIONS', name: 'Which tool' }, { ...entry, id: 'l', kind: 'LINK', name: 'Site', url: 'https://example.com/' }]) });
    const fixture = TestBed.createComponent(Help);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect([...root.querySelectorAll('li a')].map((a) => a.getAttribute('href'))).toEqual(['/content/q', '/content/g', 'https://example.com/']);
    expect(root.textContent).not.toContain('Write or edit');
    const find = root.querySelector('input') as HTMLInputElement;
    find.value = 'NOTCH';
    find.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(root.querySelectorAll('li').length).toBe(1);
  });

  it('lists and creates pages', async () => {
    const createContent = vi.fn().mockResolvedValue({ id: 'new' });
    const edition = vi.fn().mockResolvedValue({ version: 1, revision: 1, content: { title: 'Second' } });
    const saveContent = vi.fn().mockResolvedValue({});
    provide({ contents: () => Promise.resolve([{ id: 'g', kind: 'GUIDE', name: 'Guide', description: '', published: true, draft: true, changedBy: 'sam', changedAt: '2026-01-31T10:00:00' }]), createContent, edition, saveContent });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(Contents);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.textContent).toContain('with unpublished changes');
    button(root, 'New page').click();
    await fixture.whenStable();
    const title = root.querySelector('form input') as HTMLInputElement;
    title.value = 'Second';
    title.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    button(root, 'Create').click();
    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith(['/content', 'new', 'edit']));
    expect(createContent).toHaveBeenCalledWith('GUIDE', 'Second');
    expect(saveContent.mock.calls[0]?.[2]).toMatchObject({ title: 'Second', body: expect.stringContaining('<h2>Steps</h2>') });
  });
});
