// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding, outputBinding, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { MatSelectHarness } from '@angular/material/select/testing';
import { provideRouter } from '@angular/router';
import { Api } from './core/api';
import { Questions } from './core/models';
import { QuestionEditor } from './questions/question-editor';
import { QuestionPlayer } from './questions/question-player';
import { fromText, Given, newId, toText, walk } from './questions/questions';

const none = { text: '', several: false, rules: [], next: null };
const GUIDE: Questions = { steps: [
  { ...none, id: 'aim', type: 'QUESTION', title: 'Aim?', answers: [{ id: 'size', label: 'Size', next: 'detail' }, { id: 'loss', label: 'Loss', next: 'parts' }] },
  { ...none, id: 'parts', type: 'QUESTION', title: 'Which parts?', several: true, next: 'detail', answers: [{ id: 'a', label: 'A', next: 'r1' }, { id: 'b', label: 'B', next: null }] },
  {
    ...none, id: 'detail', type: 'QUESTION', title: 'Detail?', next: 'r1', answers: [{ id: 'low', label: 'Low', next: null }, { id: 'high', label: 'High', next: 'r2' }],
    rules: [
      { when: [{ question: 'parts', answers: ['a', 'b'], match: 'ALL' }, { question: 'detail', answers: ['high'], match: 'ANY' }], next: 'r3' },
      { when: [{ question: 'parts', answers: ['a', 'b'], match: 'NONE' }, { question: 'detail', answers: ['low'], match: 'ANY' }], next: 'r2' },
    ],
  },
  ...['r1', 'r2', 'r3'].map((id) => ({ ...none, id, type: 'RESULT' as const, title: `Result ${id}`, answers: [] })),
] };
const end = (given: Given) => walk(GUIDE, given).current?.id;

describe('question and answer guides', () => {
  it('choose what comes next from the answers so far', () => {
    expect(end({})).toBe('aim');
    expect(end({ aim: ['loss'] })).toBe('parts');
    expect(end({ aim: ['loss'], parts: ['a'] })).toBe('detail');
    expect(end({ aim: ['loss'], parts: ['a'], detail: ['low'] })).toBe('r1');
    expect(end({ aim: ['loss'], parts: ['a', 'b'], detail: ['high'] })).toBe('r3');
    expect(end({ aim: ['size'], detail: ['high'] })).toBe('r2');
    // An answer that is no longer on the way does not count.
    expect(end({ aim: ['size'], parts: ['a', 'b'], detail: ['low'] })).toBe('r2');
    expect(end({ aim: ['unknown'] })).toBe('aim');
    const circle: Questions = { steps: GUIDE.steps.slice(0, 1).map((s) => ({ ...s, answers: [{ id: 'x', label: 'X', next: 'aim' }] })) };
    expect(walk(circle, { aim: ['x'] }).asked.length).toBe(1);
  });

  it('fit in an address', () => {
    const given = { aim: ['loss'], parts: ['a', 'b'] };
    expect(toText(given)).toBe('aim:loss;parts:a,b');
    expect(fromText(toText(given))).toEqual(given);
    expect(fromText(undefined)).toEqual({});
    expect(newId('q', ['q1', 'q3'])).toBe('q2');
  });

  it('ask one question at a time', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {} }] });
    const given = signal<Given>({});
    const fixture = TestBed.createComponent(QuestionPlayer, {
      bindings: [inputBinding('questions', () => GUIDE), inputBinding('given', given), outputBinding<Given>('answered', (g) => given.set(g))],
    });
    const root = fixture.nativeElement as HTMLElement;
    const press = async (text: string) => {
      [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)?.click();
      await fixture.whenStable();
    };
    document.body.append(root);
    await fixture.whenStable();
    await press('Loss');
    expect(document.activeElement?.textContent).toBe('Which parts?');
    root.querySelectorAll<HTMLInputElement>('input[type=checkbox]').forEach((box) => box.click());
    await fixture.whenStable();
    await press('Continue');
    expect(root.querySelector('.asked')?.textContent).toContain('A, B');
    await press('High');
    expect(root.querySelector('.result')?.textContent).toContain('Result r3');
    expect(given()).toEqual({ aim: ['loss'], parts: ['a', 'b'], detail: ['high'] });
    root.querySelectorAll<HTMLButtonElement>('.asked button')[1]?.click();
    await fixture.whenStable();
    expect(given()).toEqual({ aim: ['loss'] });
    await press('Start again');
    expect(given()).toEqual({});
    root.remove();
  });
});

describe('the question editor', () => {
  let questions = signal(GUIDE);
  let fixture: ComponentFixture<QuestionEditor>;
  let root: HTMLElement;
  const press = async (text: string) => {
    [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)?.click();
    await fixture.whenStable();
  };

  beforeEach(async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {} }] });
    questions = signal(GUIDE);
    fixture = TestBed.createComponent(QuestionEditor, { bindings: [inputBinding('questions', questions), outputBinding<Questions>('changed', (q) => questions.set(q))] });
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  });

  it('makes a new step where an answer leads', async () => {
    expect(root.querySelector('nav li')?.textContent).toContain('→ Which parts?, Detail?');
    const [first] = await TestbedHarnessEnvironment.loader(fixture).getAllHarnesses(MatSelectHarness);
    await first?.open();
    await first?.clickOptions({ text: 'New result…' });
    await fixture.whenStable();
    expect(questions().steps[0]?.answers[0]?.next).toBe('r4');
    expect(questions().steps.at(-1)).toMatchObject({ id: 'r4', type: 'RESULT' });
  });

  it('adds rules and answers, and cleans up after a removed step', async () => {
    await press('Add rule');
    await press('Add answer');
    expect(questions().steps[0]?.rules).toEqual([{ when: [{ question: 'aim', answers: [], match: 'ANY' }], next: null }]);
    expect(questions().steps[0]?.answers.map((a) => a.id)).toEqual(['size', 'loss', 'a1']);
    root.querySelectorAll<HTMLButtonElement>('nav li button')[1]?.click();
    await fixture.whenStable();
    await press('Remove');
    const [aim, detail] = questions().steps;
    expect([aim?.answers[1]?.next, detail?.id]).toEqual([null, 'detail']);
    expect(detail?.rules.map((r) => r.when.map((c) => c.question))).toEqual([['detail'], ['detail']]);
    await press('Add question');
    expect(root.querySelector('nav [aria-current]')?.textContent).toContain('Untitled');
    await press('Move up');
    expect(questions().steps.at(-1)?.id).toBe('r3');
  });
});
