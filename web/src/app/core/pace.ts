// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse } from '@angular/common/http';

const SOONEST_MS = 2_000;
const LATEST_MS = 15_000;
const LATEST_AFTER_FAULTS_MS = 30_000;
/** Answers of a server that is busy, starting or out of reach. */
const PASSING = [0, 408, 429];

/** What people read while a page keeps trying. */
export const TRYING_AGAIN = 'The server cannot be reached at the moment. This page keeps trying.';

/** True for a fault that can be over by the next time. */
export const isPassing = (error: unknown): boolean => error instanceof HttpErrorResponse && (PASSING.includes(error.status) || error.status >= 500);

/**
 * How long to wait before asking about a run again. Something that has already taken long is asked about less often.
 *
 * @param since when this page began to ask
 * @param faults how many times in a row it did not work
 */
export const nextLook = (since: number, faults: number): number =>
  faults ? Math.min(LATEST_AFTER_FAULTS_MS, SOONEST_MS * 2 ** Math.min(faults, 10)) : Math.min(LATEST_MS, Math.max(SOONEST_MS, (Date.now() - since) / 10));
