// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, resource, Signal } from '@angular/core';
import { Api } from '../core/api';
import { RunDetail, StepSpec } from '../core/models';

/** An earlier step, and the columns of its result once it has run. */
export interface Earlier {
  id: string;
  names: string[];
}

/** What a step can read from those before it. Call this where a component is created. */
export function earlierResults(api: Api, step: Signal<StepSpec | undefined>, run: Signal<RunDetail | undefined>): Signal<Earlier[]> {
  const columns = resource({
    params: () => {
      const finished = (step()?.dependsOn ?? []).filter((id) => run()?.steps.some((s) => s.stepId === id && s.status === 'SUCCEEDED'));
      return finished.length ? JSON.stringify([run()?.run.id, ...finished]) : undefined;
    },
    loader: ({ params }) => {
      const [id = '', ...finished] = JSON.parse(params) as string[];
      return Promise.all(finished.map(async (earlier) => {
        const page = await api.rows(id, earlier, { offset: 0, limit: 1, sort: null, descending: false, search: '' });
        return { id: earlier, names: page.columns.map((c) => c.name) };
      }));
    },
  });
  return computed(() => (step()?.dependsOn ?? []).map((id) => (columns.hasValue() ? columns.value().find((c) => c.id === id) : undefined) ?? { id, names: [] }));
}
