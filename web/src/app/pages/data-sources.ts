// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, inject, resource } from '@angular/core';
import { Api, errorText } from '../core/api';
import { PageHeader } from '../shared/page-header';
import { Status } from '../shared/status';

/** Lists what tools can read. Data sources are set up in the functions, so nothing can be changed here. */
@Component({
  selector: 'app-data-sources',
  imports: [DatePipe, PageHeader, Status],
  template: `
    <app-page-header title="Data sources" about="What tools and shared lists can read. These are set up in the Azure functions, and changes appear here within a few minutes." />
    @if (sources.error(); as error) { <p class="notice problem" role="alert">{{ describe(error) }}</p> }
    @else {
      <div class="panel"><div class="table-scroll" data-tour-id="data-source-list">
        <table class="data">
          <thead><tr><th scope="col">Name</th><th scope="col">Type</th><th scope="col">What it holds</th><th scope="col">Available in</th><th scope="col">Last confirmed</th></tr></thead>
          <tbody>
            @for (s of sources.hasValue() ? sources.value() : []; track s.name) {
              <tr><td><strong>{{ s.name }}</strong></td><td>{{ typeNames[s.type] }}</td><td class="about">{{ s.description }}</td>
                <td>@if (s.sandbox) { <app-status value="SANDBOX" />&ngsp; }@if (s.live) { <app-status value="LIVE" /> }</td><td>{{ s.publishedAt + 'Z' | date }}</td></tr>
            } @empty { <tr><td colspan="5" class="nothing">{{ sources.isLoading() ? 'Loading…' : 'The functions have not published any data sources yet.' }}</td></tr> }
          </tbody>
        </table>
      </div></div>
    }
  `,
  styles: `
    .about { white-space: normal; }
  `,
})
export class DataSources {
  private readonly api = inject(Api);
  protected readonly sources = resource({ loader: () => this.api.dataSources() });
  protected readonly describe = errorText;
  protected readonly typeNames = { SQLSERVER: 'SQL Server', ANALYSIS_SERVICES: 'Analysis Services', STORAGE: 'Storage account' };
}
