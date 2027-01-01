// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
/** True if every word that was typed is somewhere in the given texts. */
export function matches(typed: string, ...texts: (string | null)[]): boolean {
  const all = texts.join(' ').toLowerCase();
  return typed.toLowerCase().split(/\s+/).every((word) => all.includes(word));
}
