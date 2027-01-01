// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { Session } from './session';

const NOT_SIGNED_IN = 401;

/** Adds the user's identity to calls to our own server, and to nothing else. If the server does not accept it, it is renewed once. */
export const signInInterceptor: HttpInterceptorFn = (request, next) => {
  if (!request.url.startsWith('/api/') || request.url === '/api/config') {
    return next(request);
  }
  const session = inject(Session);
  const send = (renew: boolean) => from(session.headers(renew)).pipe(switchMap((setHeaders) => next(request.clone({ setHeaders }))));
  return send(false).pipe(catchError((e: unknown) => (e instanceof HttpErrorResponse && e.status === NOT_SIGNED_IN ? send(true) : throwError(() => e))));
};
