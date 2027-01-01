// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
/** Sorts text in reading order, with 9 before 10. */
export const byText = (a: string, b: string): number => a.localeCompare(b, undefined, { numeric: true });
