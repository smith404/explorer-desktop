// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import type { AuthError, PublicClientApplication } from '@azure/msal-browser';
import { firstValueFrom } from 'rxjs';
import { isPassing } from './pace';

interface Config {
  development: boolean;
  tenantId: string;
  clientId: string;
}

const ROLE_KEY = 'dev-role';
/** Passes the answer of Entra ID on to this page. It must be registered in Entra ID, as docs/DEPLOY.md says. */
const RETURN_PAGE = `${location.origin}/signed-in/index.html`;
/** Only the person can solve these. Anything else is a fault that passes. */
const NEEDS_PERSON = ['InteractionRequiredAuthError', 'timed_out', 'empty_response'];

/** Roles that can be tried in local development. As in Entra ID, a person can have several. */
export const ROLES = [
  { id: 'Admin', name: 'Admin' }, { id: 'ToolAdmin', name: 'Tool Admin' }, { id: 'ContentAdmin', name: 'Content Admin' }, { id: 'ToolUser', name: 'Tool User' }, { id: 'ToolReader', name: 'Tool Reader' }, { id: 'Reader', name: 'Reader' },
];

interface Me {
  name: string;
  seesResults: boolean;
  editsTools: boolean;
  editsContent: boolean;
  runs: boolean;
  admin?: boolean;
}

/** Signs the user in with Entra ID. In local development, chosen roles are used instead. The server decides what the roles allow. */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly http = inject(HttpClient);
  private client?: PublicClientApplication;
  private scopes: string[] = [];

  readonly name = signal('');
  /** Opens tools in production and their results. Others only read help, guides and articles. */
  readonly seesResults = signal(false);
  /** Builds tools and shared lists. */
  readonly editsTools = signal(false);
  /** Writes help, guides and tours. */
  readonly editsContent = signal(false);
  /** Runs tools. */
  readonly runs = signal(false);
  /** Looks after the whole application. */
  readonly admin = signal(false);
  readonly development = signal(false);
  readonly problem = signal('');

  /** True if trying again can help, such as when the server was starting. */
  readonly canRetry = signal(false);
  /** True while requests wait for this person to sign in again. */
  readonly expired = signal(false);
  /** Why signing in again did not work. */
  readonly expiredProblem = signal('');
  private waiting?: { until: Promise<void>; done: () => void };

  async start(): Promise<void> {
    try {
      const config = await firstValueFrom(this.http.get<Config>('/api/config'));
      this.development.set(config.development);
      if (!config.development && !(await this.signIn(config))) {
        return;
      }
      const me = await firstValueFrom(this.http.get<Me>('/api/me'));
      this.name.set(me.name);
      this.seesResults.set(me.seesResults);
      this.editsTools.set(me.editsTools);
      this.editsContent.set(me.editsContent);
      this.runs.set(me.runs);
      this.admin.set(!!me.admin);
    } catch (e) {
      this.explain(e);
    }
  }

  private explain(error: unknown): void {
    this.canRetry.set(true);
    if (error instanceof HttpErrorResponse && error.status === 403) {
      this.canRetry.set(false);
      this.problem.set('You are signed in, but nobody has given you access to this application yet. Ask an administrator for a role.');
    } else if (isPassing(error)) {
      this.problem.set('The server is not available at the moment. Please try again in a few minutes.');
    } else {
      this.problem.set('You could not be signed in.');
    }
  }

  retry(): void {
    location.assign('/');
  }

  /**
   * Headers that identify the user to the server. If the sign-in has expired, this waits until the user has signed in again.
   *
   * @param renew true if the server did not accept the last ones
   */
  async headers(renew = false): Promise<Record<string, string>> {
    if (this.development()) {
      return { 'X-Dev-Role': this.developmentRoles().join(',') };
    }
    const account = this.client?.getActiveAccount();
    if (!this.client || !account) {
      return {};
    }
    try {
      const token = await this.client.acquireTokenSilent({ scopes: this.scopes, account, forceRefresh: renew, redirectUri: RETURN_PAGE });
      return { Authorization: `Bearer ${token.accessToken}` };
    } catch (e) {
      if (!NEEDS_PERSON.some((reason) => [(e as AuthError).name, (e as AuthError).errorCode].includes(reason))) {
        throw new HttpErrorResponse({ status: 0, statusText: 'The sign-in service could not be reached' });
      }
      await this.untilSignedIn();
      return this.headers();
    }
  }

  /** Every request that comes in the meantime waits for the same answer, so nothing on the page is lost. */
  private untilSignedIn(): Promise<void> {
    if (!this.waiting) {
      let done = (): void => undefined;
      const until = new Promise<void>((resolve) => { done = resolve; });
      this.waiting = { until, done };
      this.expired.set(true);
    }
    return this.waiting.until;
  }

  /** Opens a small window, so the page stays as it is. Browsers only allow this after a click. */
  async signInAgain(): Promise<void> {
    const before = this.client?.getActiveAccount();
    if (!this.client || !before) {
      return;
    }
    this.expiredProblem.set('');
    try {
      const { account } = await this.client.acquireTokenPopup({ scopes: this.scopes, account: before, redirectUri: RETURN_PAGE });
      if (account.homeAccountId !== before.homeAccountId) {
        // What is on the page belongs to the person who wrote it.
        this.expiredProblem.set(`This page was opened by ${before.username}. Sign in as the same person, or reload the page to change.`);
        return;
      }
      this.client.setActiveAccount(account);
      this.expired.set(false);
      this.waiting?.done();
      this.waiting = undefined;
    } catch {
      this.expiredProblem.set('That did not work. Allow this page to open a window, and try again.');
    }
  }

  developmentRoles(): string[] {
    const known = (sessionStorage.getItem(ROLE_KEY) ?? '').split(',').filter((id) => ROLES.some((r) => r.id === id));
    return known.length ? known : ['Admin'];
  }

  useDevelopmentRoles(roles: string[]): void {
    sessionStorage.setItem(ROLE_KEY, roles.join(','));
    location.assign('/');
  }

  /** Returns false if the browser is leaving for the sign-in page. */
  private async signIn(config: Config): Promise<boolean> {
    const { createStandardPublicClientApplication } = await import('@azure/msal-browser');
    this.scopes = [`api://${config.clientId}/access`];
    const client = await createStandardPublicClientApplication({
      auth: {
        clientId: config.clientId,
        authority: `https://login.microsoftonline.com/${config.tenantId}`,
        redirectUri: location.origin,
      },
      cache: { cacheLocation: 'sessionStorage' },
    }) as PublicClientApplication;
    const result = await client.handleRedirectPromise();
    const account = result?.account ?? client.getAllAccounts()[0];
    if (!account) {
      await client.loginRedirect({ scopes: this.scopes });
      return false;
    }
    client.setActiveAccount(account);
    this.client = client;
    return true;
  }
}
