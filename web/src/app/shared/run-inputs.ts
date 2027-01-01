// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
const MAX_SHOWN = 10;

/** Shortens long lists, and shows table rows as "IT: -2". */
function describeValue(value: unknown): string {
  if (!Array.isArray(value)) {
    return String(value ?? '');
  }
  const parts = value.map((v: unknown) => {
    if (v === null || typeof v !== 'object') {
      return String(v);
    }
    const { key, ...cells } = v as Record<string, unknown>;
    return `${String(key)}: ${Object.values(cells).join(', ')}`;
  });
  return parts.length > MAX_SHOWN ? `${parts.slice(0, MAX_SHOWN).join('; ')} and ${parts.length - MAX_SHOWN} more` : parts.join('; ');
}

const parse = (inputs: string | undefined): Record<string, unknown> => JSON.parse(inputs ?? '{}') as Record<string, unknown>;

/** What was chosen for a run, as names and text. */
export const describeInputs = (inputs: string | undefined): [string, string][] =>
  Object.entries(parse(inputs)).map(([k, v]): [string, string] => [k, describeValue(v)]).filter(([, v]) => v);

/** Choices that are not the same in two runs. */
export function changedInputs(before: string, after: string): { name: string; before: string; after: string }[] {
  const [old, now] = [parse(before), parse(after)];
  return [...new Set([...Object.keys(old), ...Object.keys(now)])]
    .filter((name) => JSON.stringify(old[name] ?? null) !== JSON.stringify(now[name] ?? null))
    .map((name) => ({ name, before: describeValue(old[name]), after: describeValue(now[name]) }));
}
