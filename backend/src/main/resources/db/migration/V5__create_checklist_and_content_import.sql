-- Content imported from content/ at startup (ADR 0006, point 6; M2-12). Public content only: no personal data.

-- One row per file and per import that changed something for it: imported (new revision), withdrawn (file deleted),
-- or rejected (invalid: nothing of the import was applied). An unchanged file writes nothing.
CREATE TABLE content_import (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    path        text NOT NULL CHECK (path ~ '^(checklists|directory/(cemeteries|consulates|authorities))/[a-z0-9-]+\.yaml$'),
    kind        text NOT NULL CHECK (kind IN ('CHECKLIST', 'CEMETERY', 'CONSULATE', 'AUTHORITY')),
    content_key text NOT NULL CHECK (content_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(content_key) <= 60),
    result      text NOT NULL CHECK (result IN ('IMPORTED', 'WITHDRAWN', 'REJECTED')),
    sha256      text CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    revision    integer CHECK (revision >= 1),
    -- Rejected files only: "<JSON pointer> [<rule>]" as validateContent prints them, never a value.
    errors      text[],
    git_commit  text CHECK (git_commit ~ '^[0-9a-f]{7,40}$'),
    imported_at timestamptz NOT NULL,
    -- "errors IS NOT NULL AND ...": cardinality(NULL) > 0 is NULL, which a CHECK would accept.
    CONSTRAINT content_import_result_fields CHECK (CASE result
        WHEN 'IMPORTED' THEN sha256 IS NOT NULL AND revision IS NOT NULL AND errors IS NULL
        WHEN 'WITHDRAWN' THEN sha256 IS NULL AND revision IS NULL AND errors IS NULL
        ELSE sha256 IS NOT NULL AND revision IS NULL AND errors IS NOT NULL AND cardinality(errors) > 0 END)
);

CREATE UNIQUE INDEX content_import_revision_unique ON content_import (path, revision) WHERE result = 'IMPORTED';
-- A rejected file is recorded once, not at every restart.
CREATE UNIQUE INDEX content_import_rejected_once ON content_import (path, sha256) WHERE result = 'REJECTED';
-- The import reads the last state of each path.
CREATE INDEX content_import_path_idx ON content_import (path, imported_at);

-- Checklists of the 72 hours (A1, A2, N11), one per region and destination, never edited in the database.
CREATE TABLE checklist (
    region       text NOT NULL CHECK (region IN ('BRUSSELS', 'WALLONIA', 'FLANDERS')),
    destination  text NOT NULL CHECK (destination IN ('BURIAL_BE', 'REPATRIATION_MA', 'REPATRIATION_TR', 'REPATRIATION_OTHER', 'UNDECIDED')),
    status       text NOT NULL CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED')),
    revision     integer NOT NULL CHECK (revision >= 1),
    -- The validated file as in the YAML (reviewers, retired_step_ids, summary, steps): the API builds its answer from it.
    content      jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    sha256       text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    imported_at  timestamptz NOT NULL,
    withdrawn_at timestamptz,
    PRIMARY KEY (region, destination)
);
