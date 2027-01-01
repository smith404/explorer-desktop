// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Answer, Condition, GuideStep, Questions } from '../core/models';

/** Ids of the chosen answers, by question. */
export type Given = Record<string, string[]>;

/** The questions answered so far, and the question or result that comes next. */
export interface Walk {
  asked: { step: GuideStep; chosen: Answer[] }[];
  current?: GuideStep;
}

export const EMPTY_QUESTIONS: Questions = { steps: [] };

function fits({ question, answers, match }: Condition, given: Given): boolean {
  const chosen = given[question] ?? [];
  if (match === 'ALL') {
    return answers.every((a) => chosen.includes(a));
  }
  const any = answers.some((a) => chosen.includes(a));
  return match === 'NONE' ? !any : any;
}

/** The step after a question: the first rule that fits decides, then the chosen answer, then the question itself. */
function after(step: GuideStep, given: Given): string | null {
  const rule = step.rules.find((r) => r.when.length && r.when.every((c) => fits(c, given)));
  const answer = step.several ? undefined : step.answers.find((a) => a.id === given[step.id]?.[0]);
  return rule?.next || answer?.next || step.next;
}

/** Follows the answers from the start. Answers to questions that are no longer on the way are ignored. */
export function walk({ steps }: Questions, given: Given): Walk {
  const asked: Walk['asked'] = [];
  const used: Given = {};
  let current: GuideStep | undefined = steps[0];
  while (current && current.type === 'QUESTION' && !used[current.id]) {
    const step: GuideStep = current;
    const chosen = step.answers.filter((a) => given[step.id]?.includes(a.id));
    if (!chosen.length) {
      break;
    }
    used[step.id] = chosen.map((a) => a.id);
    asked.push({ step, chosen });
    const next = after(step, used);
    current = steps.find((s) => s.id === next);
  }
  return { asked, current };
}

/** Writes answers so that they fit in an address, such as aim:size;detail:country,holding. */
export const toText = (given: Given): string => Object.entries(given).map(([id, answers]) => `${id}:${answers.join(',')}`).join(';');

export const fromText = (text: string | undefined): Given =>
  Object.fromEntries((text ?? '').split(';').map((part) => part.split(':')).filter((p) => p[0] && p[1]).map(([id, answers]) => [id, (answers ?? '').split(',')]));

/** An id that is not used yet, such as q3. */
export function newId(letter: string, used: string[]): string {
  let n = 1;
  while (used.includes(letter + n)) {
    n++;
  }
  return letter + n;
}

export const newStep = (type: GuideStep['type'], steps: GuideStep[]): GuideStep => ({
  id: newId(type === 'QUESTION' ? 'q' : 'r', steps.map((s) => s.id)), type, title: '', text: '', several: false,
  answers: type === 'QUESTION' ? [{ id: 'a1', label: '', next: null }, { id: 'a2', label: '', next: null }] : [], rules: [], next: null,
});
