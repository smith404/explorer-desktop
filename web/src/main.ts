// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DATE_PIPE_DEFAULT_OPTIONS } from '@angular/common';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { inject, provideAppInitializer } from '@angular/core';
import { MAT_FORM_FIELD_DEFAULT_OPTIONS } from '@angular/material/form-field';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { App } from './app/app';
import { signInInterceptor } from './app/core/sign-in.interceptor';
import { Session } from './app/core/session';
import { routes } from './app/routes';

bootstrapApplication(App, {
  providers: [
    { provide: DATE_PIPE_DEFAULT_OPTIONS, useValue: { dateFormat: 'd MMM y, HH:mm' } },
    { provide: MAT_FORM_FIELD_DEFAULT_OPTIONS, useValue: { appearance: 'outline', subscriptSizing: 'dynamic' } },
    provideRouter(routes, withComponentInputBinding()),
    provideHttpClient(withInterceptors([signInInterceptor])),
    provideAppInitializer(() => inject(Session).start()),
  ],
}).catch((error: unknown) => console.error(error));
