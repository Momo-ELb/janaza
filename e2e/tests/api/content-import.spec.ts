import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

import type { Pool } from 'pg';

import { expect, test } from '../../support/fixtures';

// The import of content/ at startup (M2-12 spec, sections 1 and 3; ADR 0006, point 6): the backend image embeds the
// content of its commit, and imports each new or changed file once, recording its SHA-256, its revision and the commit
// (GIT_COMMIT, set by infra/bootstrap.sh). The e2e stack is built from this checkout: what it imported must be exactly
// the files of content/, whatever the import that brought each of them in.

const REPOSITORY = path.resolve(__dirname, '..', '..', '..');
const CONTENT = path.join(REPOSITORY, 'content');
/** The folders the import reads, and the kind of their files (content_import.kind). */
const FOLDERS = {
  checklists: 'CHECKLIST',
  'directory/authorities': 'AUTHORITY',
  'directory/cemeteries': 'CEMETERY',
  'directory/consulates': 'CONSULATE',
} as const;

interface ContentFile {
  /** As content_import.path: "directory/cemeteries/cimetiere-vogelenzang-anderlecht.yaml". */
  path: string;
  kind: string;
  key: string;
  sha256: string;
}

const sha256 = (bytes: Buffer): string => createHash('sha256').update(bytes).digest('hex');

/** Code-point order, the same in every locale. */
const byKey = (a: { key: string }, b: { key: string }): number => (a.key < b.key ? -1 : a.key > b.key ? 1 : 0);

/** The files of content/ that the import reads, with the SHA-256 of their bytes. */
function contentFiles(): ContentFile[] {
  return Object.entries(FOLDERS).flatMap(([folder, kind]) =>
    readdirSync(path.join(CONTENT, folder))
      .filter((name) => name.endsWith('.yaml'))
      .map((name) => ({
        path: `${folder}/${name}`,
        kind,
        key: name.replace(/\.yaml$/, ''),
        sha256: sha256(readFileSync(path.join(CONTENT, folder, name))),
      })),
  );
}

interface ImportRow {
  path: string;
  kind: string;
  contentKey: string;
  result: string;
  sha256: string | null;
  revision: number | null;
  errors: string[] | null;
  gitCommit: string | null;
}

/** The last state of each path the import ever wrote: its latest IMPORTED or WITHDRAWN line (spec section 3, step 2). */
async function lastStates(db: Pool): Promise<ImportRow[]> {
  const { rows } = await db.query<ImportRow>(
    `select distinct on (path) path, kind, content_key as "contentKey", result, sha256, revision, errors,
            git_commit as "gitCommit"
     from content_import where result in ('IMPORTED', 'WITHDRAWN')
     order by path, imported_at desc, id desc`,
  );
  return rows;
}

/** The bytes of a content file at a commit of the repository, or undefined without git or without that commit. */
function fileAtCommit(commit: string, file: string): Buffer | undefined {
  try {
    return execFileSync('git', ['-C', REPOSITORY, 'show', `${commit}:content/${file}`], {
      stdio: ['ignore', 'pipe', 'ignore'],
      maxBuffer: 16 * 1024 * 1024,
    });
  } catch {
    return undefined;
  }
}

test.describe('Content import at startup (M2-12, ADR 0006)', () => {
  test('has imported every file of content/, as it is in the repository', async ({ db }) => {
    const files = contentFiles();
    const states = await lastStates(db);
    const imported = states.filter((state) => state.result === 'IMPORTED');

    expect(files.length, 'content files in the repository').toBeGreaterThan(0);
    expect(
      imported.map(({ path: file, kind, contentKey, sha256: hash }) => ({
        path: file,
        kind,
        key: contentKey,
        sha256: hash,
      })),
      'the files whose last state is IMPORTED are those of content/, with the SHA-256 of their bytes',
    ).toEqual(expect.arrayContaining(files));
    expect(imported.map((state) => state.path).sort()).toEqual(files.map((file) => file.path).sort());
    for (const state of imported) {
      expect(state.revision, state.path).toBeGreaterThanOrEqual(1);
      expect(state.errors, state.path).toBeNull();
    }
  });

  test('records on each import the commit whose files it imported (GIT_COMMIT)', async ({ db }) => {
    const states = (await lastStates(db)).filter((state) => state.result === 'IMPORTED');
    expect(states.length).toBeGreaterThan(0);
    const head = execFileSync('git', ['-C', REPOSITORY, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim();
    test.info().annotations.push({
      type: 'imports',
      description: `${states.filter((state) => state.gitCommit === head).length} of ${states.length} files last imported by HEAD ${head}`,
    });

    for (const state of states) {
      await test.step(state.path, () => {
        // infra/bootstrap.sh builds the image with the HEAD of the checkout.
        expect(state.gitCommit, 'commit of the image').toMatch(/^[0-9a-f]{40}$/);
        const bytes = fileAtCommit(state.gitCommit ?? '', state.path);
        expect(bytes, `commit ${state.gitCommit ?? ''} is in this clone`).toBeDefined();
        expect(sha256(bytes ?? Buffer.alloc(0)), 'the file at the recorded commit is the one imported').toBe(
          state.sha256,
        );
      });
    }
  });

  test('has rejected none of the files of content/', async ({ db }) => {
    const hashes = contentFiles().map((file) => file.sha256);

    const { rows } = await db.query<{ path: string; errors: string[] }>(
      `select path, errors from content_import where result = 'REJECTED' and sha256 = any($1::text[])`,
      [hashes],
    );

    expect(rows).toEqual([]);
  });

  test('stores each file in its table, active, at the revision of its last import', async ({ db }) => {
    const states = new Map(
      (await lastStates(db)).filter((state) => state.result === 'IMPORTED').map((state) => [state.path, state]),
    );
    const files = contentFiles();
    const ofKinds = (...kinds: string[]) => files.filter((file) => kinds.includes(file.kind));
    const expected = (kinds: string[]) =>
      ofKinds(...kinds)
        .map((file) => ({ key: file.key, revision: states.get(file.path)?.revision }))
        .sort(byKey);

    const { rows: checklists } = await db.query<{ key: string; revision: number }>(
      // The key of a checklist file is its SHA-256 here: the table is keyed by region and destination.
      'select sha256 as key, revision from checklist where withdrawn_at is null and sha256 = any($1::text[])',
      [ofKinds('CHECKLIST').map((file) => file.sha256)],
    );
    expect(checklists.sort(byKey), 'checklists').toEqual(
      ofKinds('CHECKLIST')
        .map((file) => ({ key: file.sha256, revision: states.get(file.path)?.revision }))
        .sort(byKey),
    );

    const { rows: cemeteries } = await db.query<{ key: string; revision: number }>(
      'select key, revision from cemetery where withdrawn_at is null and key = any($1::text[])',
      [ofKinds('CEMETERY').map((file) => file.key)],
    );
    expect(cemeteries.sort(byKey), 'cemeteries').toEqual(expected(['CEMETERY']));

    const { rows: organizations } = await db.query<{ key: string; revision: number }>(
      `select content_key as key, content_revision as revision from organization
       where managed_by = 'CONTENT' and withdrawn_at is null and content_key = any($1::text[])`,
      [ofKinds('AUTHORITY', 'CONSULATE').map((file) => file.key)],
    );
    expect(organizations.sort(byKey), 'authorities and consulates').toEqual(expected(['AUTHORITY', 'CONSULATE']));
  });
});
