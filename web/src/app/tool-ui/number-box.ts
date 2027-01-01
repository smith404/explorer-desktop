// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Directive, effect, ElementRef, inject, input, output } from '@angular/core';

/**
 * Keeps a number box in step with a value without disturbing someone who is typing. After "-" or "1e" the browser says that the
 * box is empty. Writing that back would erase the sign, so that -3 becomes 3.
 */
@Directive({ selector: 'input[appNumber]', host: { '(input)': 'typed()' } })
export class NumberBox {
  private readonly box = inject<ElementRef<HTMLInputElement>>(ElementRef).nativeElement;
  readonly appNumber = input.required<string>();
  /** True while the box holds something that is not a number, which is then left alone. */
  readonly unfinished = input(false);
  /** What was typed, or null while it is not yet a number. */
  readonly numberChange = output<string | null>();

  constructor() {
    effect(() => {
      const wanted = this.appNumber();
      if (!this.unfinished() && (this.box.value !== wanted || this.box.validity.badInput)) {
        this.box.value = wanted;
      }
    });
  }

  protected typed(): void {
    this.numberChange.emit(this.box.validity.badInput ? null : this.box.value);
  }
}
