// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Content, ContentKind } from '../core/models';

export interface Template {
  name: string;
  about: string;
  kind: ContentKind;
  content: Partial<Content>;
}

const step = (title: string, text: string): string => `<li><p><strong>${title}</strong> ${text}</p></li>`;

/** What a new page can start from. */
export const TEMPLATES: Template[] = [
  {
    name: 'How-to guide', about: 'Steps to get something done', kind: 'GUIDE',
    content: { body: `<p>What this guide helps with, in a sentence.</p>
<div class="callout note"><p>What people need before they start.</p></div>
<h2>Steps</h2>
<ol>${step('First step.', 'What to do.')}${step('Second step.', 'What to do.')}</ol>
<h2>If something goes wrong</h2>
<details><summary>A common problem</summary><div data-type="detailsContent"><p>How to solve it.</p></div></details>` },
  },
  {
    name: 'About a tool', about: 'What a tool answers, its choices and its results', kind: 'GUIDE',
    content: { body: `<p>The question this tool answers.</p>
<h2>What to choose</h2>
<table><tbody><tr><th><p>Choice</p></th><th><p>What it means</p></th></tr><tr><td><p></p></td><td><p></p></td></tr></tbody></table>
<h2>How to read the results</h2>
<p>What the charts and figures show.</p>
<h2>Limits</h2>
<div class="callout warning"><p>What the tool does not cover.</p></div>` },
  },
  { name: 'Article', about: 'Background, news or an explanation', kind: 'ARTICLE', content: {} },
  {
    name: 'Frequently asked questions', about: 'Answers that open when they are clicked', kind: 'ARTICLE',
    content: { body: ['First question?', 'Second question?'].map((q) => `<details><summary>${q}</summary><div data-type="detailsContent"><p>The answer.</p></div></details>`).join('\n') },
  },
  {
    name: 'Question and answer guide', about: 'Each question depends on earlier answers, and leads to advice', kind: 'QUESTIONS',
    content: { questions: { steps: [
      { id: 'q1', type: 'QUESTION', title: 'What do you want to do?', text: '', several: false, rules: [], next: null, answers: [{ id: 'a1', label: 'First answer', next: 'q2' }, { id: 'a2', label: 'Second answer', next: 'r1' }] },
      { id: 'q2', type: 'QUESTION', title: 'A question that only follows the first answer', text: '', several: false, rules: [], next: 'r1', answers: [{ id: 'a1', label: 'Yes', next: null }, { id: 'a2', label: 'No', next: 'r2' }] },
      { id: 'r1', type: 'RESULT', title: 'One result', text: '', several: false, answers: [], rules: [], next: null },
      { id: 'r2', type: 'RESULT', title: 'Another result', text: '', several: false, answers: [], rules: [], next: null },
    ] } },
  },
  { name: 'Guided tour', about: 'Messages that point at parts of the screen', kind: 'TOUR', content: {} },
  { name: 'External site', about: 'A link that people find when they search', kind: 'LINK', content: {} },
];
