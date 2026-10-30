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
// Since V7, each import line also records the import format (format version and fingerprint of the schemas): when it
// changes, every file is imported again, once, at its next revision. A volume that predates V7 holds lines without
// format, so its first start after V7 imports every file again (M2-12 amendment, as delivered). The tests below hold
// on a new volume as on a reused one: they check the history of each file, never a revision number.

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
  /** V7: the version of the mapping from files to rows, on IMPORTED lines; null on the lines of before V7. */
  formatVersion: number | null;
  /** V7: the fingerprint of content/schema/ the file was imported with. */
  schemasSha256: string | null;
}

const IMPORT_COLUMNS = `path, kind, content_key as "contentKey", result, sha256, revision, errors, git_commit as "gitCommit",
  format_version as "formatVersion", schemas_sha256 as "schemasSha256"`;

/** The last state of each path the import ever wrote: its latest IMPORTED or WITHDRAWN line (spec section 3, step 2). */
async function lastStates(db: Pool): Promise<ImportRow[]> {
  const { rows } = await db.query<ImportRow>(
    `select distinct on (path) ${IMPORT_COLUMNS}
     from content_import where result in ('IMPORTED', 'WITHDRAWN')
     order by path, imported_at desc, id desc`,
  );
  return rows;
}

/** Every IMPORTED and WITHDRAWN line of each path, oldest first. */
async function histories(db: Pool): Promise<Map<string, ImportRow[]>> {
  const { rows } = await db.query<ImportRow>(
    `select ${IMPORT_COLUMNS} from content_import where result in ('IMPORTED', 'WITHDRAWN')
     order by path, imported_at, id`,
  );
  const byPath = new Map<string, ImportRow[]>();
  for (const row of rows) byPath.set(row.path, [...(byPath.get(row.path) ?? []), row]);
  return byPath;
}

/**
 * The fingerprint of the schemas of content/schema/, as the backend computes it (ContentImporter.schemasSha256): the
 * SHA-256 of "<path>\0<SHA-256 of the file>\n" for each schema, in the order of the paths.
 */
function schemasFingerprint(): string {
  const lines = readdirSync(path.join(CONTENT, 'schema'))
    .filter((name) => name.endsWith('.schema.json'))
    .map((name) => `schema/${name}`)
    .sort()
    .map((schema) => `${schema}\u0000${sha256(readFileSync(path.join(CONTENT, schema)))}\n`);
  return sha256(Buffer.from(lines.join(''), 'utf8'));
}

/** Two import lines of the same bytes with the same import format. */
const sameImport = (a: ImportRow, b: ImportRow): boolean =>
  a.sha256 === b.sha256 && a.formatVersion === b.formatVersion && a.schemasSha256 === b.schemasSha256;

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

  test('records on the last import of each file the import format of the backend and the schemas of content/', async ({
    db,
  }) => {
    const imported = (await lastStates(db)).filter((state) => state.result === 'IMPORTED');
    expect(imported.length).toBeGreaterThan(0);

    const versions = new Set(imported.map((state) => state.formatVersion));
    expect([...versions], "one import format for every file, the running backend's").toHaveLength(1);
    expect(Number.isInteger(imported[0]?.formatVersion)).toBe(true);
    expect(imported[0]?.formatVersion).toBeGreaterThanOrEqual(1);
    const fingerprint = schemasFingerprint();
    for (const state of imported) {
      expect(state.schemasSha256, `${state.path}: imported with the schemas of content/schema/`).toBe(fingerprint);
    }
  });

  test('imports a file again only when its bytes or the import format change, at the next revision', async ({ db }) => {
    const byPath = await histories(db);
    expect(byPath.size).toBeGreaterThan(0);

    for (const [file, lines] of byPath) {
      await test.step(file, () => {
        // A revision never goes back nor skips a number, through every restart, rollback and the re-import of V7.
        const revisions = lines.filter((line) => line.result === 'IMPORTED').map((line) => line.revision ?? 0);
        const first = revisions[0] ?? 1;
        expect(first).toBeGreaterThanOrEqual(1);
        expect(revisions, 'revisions of the IMPORTED lines, oldest first').toEqual(
          revisions.map((_, index) => first + index),
        );
        // A restart imports nothing that is already imported: an IMPORTED line right after another one changes the
        // bytes or the import format. A file withdrawn and added back again is imported again, unchanged or not.
        lines.forEach((line, index) => {
          const previous = lines[index - 1];
          if (line.result !== 'IMPORTED' || previous?.result !== 'IMPORTED') return;
          expect(
            sameImport(line, previous),
            `revision ${line.revision ?? '?'} imports again what revision ${previous.revision ?? '?'} imported`,
          ).toBe(false);
        });
      });
    }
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
