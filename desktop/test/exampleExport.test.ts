import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { gunzipSync } from 'node:zlib';
import test from 'node:test';
import { reviewDrawing } from '../../controller/src/house-drawing.ts';
import { mergeBase } from '../src/studio/base.ts';
import { planOf } from '../src/studio/drawing.ts';
import { exampleList, loadExample } from '../src/studio/exampleDesigns.ts';
import { schematicBytes } from '../src/studio/schematic.ts';

// StudioFileTest.java reads the same files with the server's own code and the game's registry. After a wanted change write
// them anew: OLYMPUS_WRITE_VECTORS=1 node --test test/exampleExport.test.ts
const folder = new URL('../../server/src/test/resources/studio/', import.meta.url);

test('every example is saved as the very file that the server test reads', async () => {
  for (const { id } of exampleList) {
    const example = await loadExample(id);
    const plan = example.kind === 'base' ? mergeBase(example.design)! : planOf(reviewDrawing(example.drawing, { limits: 'studio' }), 'Example');
    const bytes = await schematicBytes(plan), file = new URL(id + '.schem', folder);
    if (process.env.OLYMPUS_WRITE_VECTORS) { await mkdir(folder, { recursive: true }); await writeFile(file, bytes); }
    assert.ok(gunzipSync(await readFile(file)).equals(gunzipSync(bytes)), id + '.schem is not what the Studio writes today');
  }
});
