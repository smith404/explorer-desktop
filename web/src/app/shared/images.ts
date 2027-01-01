// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inject, Injectable, signal } from '@angular/core';
import { Api } from '../core/api';

const LONGEST_SIDE = 1600;
const LARGE_FILE = 1_000_000;

const asDataUrl = (blob: Blob): Promise<string> => new Promise((done, fail) => {
  const reader = new FileReader();
  reader.onload = () => done(reader.result as string);
  reader.onerror = () => fail(new Error('The picture could not be read'));
  reader.readAsDataURL(blob);
});

/** Makes large photos and screenshots smaller, so that pages open quickly. */
async function shrink(file: Blob): Promise<Blob> {
  if (file.size < LARGE_FILE || file.type === 'image/gif') {
    return file;
  }
  const picture = await createImageBitmap(file);
  const scale = Math.min(1, LONGEST_SIDE / Math.max(picture.width, picture.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(picture.width * scale);
  canvas.height = Math.round(picture.height * scale);
  canvas.getContext('2d')?.drawImage(picture, 0, 0, canvas.width, canvas.height);
  const smaller = await new Promise<Blob | null>((done) => canvas.toBlob(done, 'image/webp', 0.9));
  return smaller && smaller.size < file.size ? smaller : file;
}

/** Pictures in guides and articles. They need the user's sign-in, so the browser cannot fetch them by address. */
@Injectable({ providedIn: 'root' })
export class Images {
  private readonly api = inject(Api);
  private readonly loaded = signal<Record<string, string>>({});
  private readonly loading = new Map<string, Promise<string>>();

  /** The picture as a data address, or undefined if it has not been loaded. */
  shown(id: string): string | undefined {
    return this.loaded()[id];
  }

  /** Returns an empty text if there is no such picture. */
  load(id: string): Promise<string> {
    const started = this.loading.get(id) ?? this.api.image(id).then(asDataUrl).catch(() => '');
    if (!this.loading.has(id)) {
      this.loading.set(id, started);
      void started.then((url) => {
        if (url) {
          this.loaded.update((all) => ({ ...all, [id]: url }));
        } else {
          // It may only have been a short fault, so the next page that needs the picture asks again.
          this.loading.delete(id);
        }
      });
    }
    return started;
  }

  /** Stores a picture and returns its id. */
  async add(file: Blob): Promise<string> {
    return (await this.api.addImage(await shrink(file))).id;
  }
}
