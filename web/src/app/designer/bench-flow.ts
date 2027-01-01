// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inject, Injectable } from '@angular/core';
import { Definition, StepType } from '../core/models';
import { FlowState } from '../flow/flow-state';
import { DesignState } from './design-state';

/** The steps of the tool on the workbench. They share the page's definition and its undo, so there is only one of each. */
@Injectable()
export class BenchFlow extends FlowState {
  private readonly design = inject(DesignState);
  override readonly definition = this.design.definition;
  override readonly canUndo = this.design.canUndo;
  override readonly canRedo = this.design.canRedo;
  override readonly unsaved = this.design.unsaved;

  protected override record(definition: Definition, key: string | null): void {
    this.design.adopt(definition, key);
  }

  override undo(): void {
    this.design.undo();
  }

  override redo(): void {
    this.design.redo();
  }

  /** A new step is what the settings are about next. */
  override add(type: StepType): void {
    super.add(type);
    this.design.selectedId.set(null);
  }
}
