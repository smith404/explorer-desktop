// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { Api } from './core/api';
import { Outcome } from './core/models';
import { Session } from './core/session';
import { Transfer } from './pages/transfer';

const outcome = (part: Partial<Outcome>): Outcome =>
  ({ kind: 'TOOL', name: 'Stress', id: 't', action: 'REPLACE_DRAFT', version: 1, revision: null, overwrites: false, errors: [], problems: [], notes: [], ...part });

async function open(api: object, admin = true) {
  TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), { provide: Api, useValue: {
    tools: (kind = 'TOOL') => Promise.resolve([{ id: kind, kind, name: `My ${kind}` }]), contents: () => Promise.resolve([{ id: 'g', kind: 'GUIDE', name: 'Guide' }]), ...api } }] });
  TestBed.inject(Session).editsTools.set(admin);
  TestBed.inject(Session).editsContent.set(true);
  const fixture = TestBed.createComponent(Transfer);
  const root = fixture.nativeElement as HTMLElement;
  await fixture.whenStable();
  const button = (text: string) => [...root.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(text));
  const choose = async (text: string) => {
    const file = root.querySelector('input[type=file]') as HTMLInputElement;
    Object.defineProperty(file, 'files', { configurable: true, value: [{ name: 'tool.json', text: () => Promise.resolve(text) }] });
    file.dispatchEvent(new Event('change'));
    await vi.waitFor(() => expect(root.textContent).toContain('What will happen'));
    await fixture.whenStable();
  };
  return { fixture, root, button, choose };
}

describe('import and export', () => {
  it('shows what will happen, and asks before replacing changes', async () => {
    const importPackage = vi.fn().mockResolvedValue([outcome({ action: 'REPLACE_DRAFT' })]);
    const { fixture, root, button, choose } = await open({ checkPackage: () => Promise.resolve([outcome({ overwrites: true, problems: ['Step a needs a query'] })]), importPackage });
    await choose('{}');
    expect(root.textContent).toContain('To fix before testing: Step a needs a query');
    expect(button('Import as drafts')?.disabled).toBe(true);
    [...root.querySelectorAll('mat-checkbox')].find((c) => c.textContent?.includes('Replace drafts'))?.querySelector('input')?.click();
    await fixture.whenStable();
    button('Import as drafts')?.click();
    await vi.waitFor(() => expect(importPackage).toHaveBeenCalledWith('{}', true));
    await fixture.whenStable();
    expect(root.querySelector('td a')?.getAttribute('href')).toBe('/tools/t/design/latest');
  });

  it('does not import mistakes, and copies them for whoever wrote the file', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    const { button, choose } = await open({ checkPackage: () => Promise.resolve([outcome({ action: 'FAIL', errors: ['name is missing'] })]) });
    await choose('{}');
    expect(button('Import as drafts')?.disabled).toBe(true);
    button('Copy the messages')?.click();
    await vi.waitFor(() => expect(writeText).toHaveBeenCalledWith('Stress: name is missing'));
  });

  it('offers a Content Admin only content', async () => {
    const tools = vi.fn();
    const { root } = await open({ tools }, false);
    expect(tools).not.toHaveBeenCalled();
    expect([...root.querySelectorAll('.items mat-checkbox')].map((c) => c.textContent?.trim())).toEqual(['Guide How-to guide']);
    expect(root.textContent).not.toMatch(/shared lists|table and column/);
  });

  it('exports what is ticked', async () => {
    const exportPackage = vi.fn().mockResolvedValue('{}');
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
    const { fixture, root, button } = await open({ exportPackage });
    root.querySelectorAll<HTMLInputElement>('.items input').forEach((box) => box.click());
    await fixture.whenStable();
    expect(button('Export 3')).toBeDefined();
    button('Export 3')?.click();
    await vi.waitFor(() => expect(exportPackage).toHaveBeenCalledWith(['TOOL', 'LIST', 'g'], true));
  });
});
