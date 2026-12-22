-- Production upgrades: encrypted GitHub tokens, review versioning & history constraints, PR head SHA, and indexes

-- 1. Widen github_accounts.access_token to TEXT for AES-GCM encrypted payload storage
ALTER TABLE github_accounts
    ALTER COLUMN access_token TYPE TEXT;

-- Remove legacy unencrypted mock demo token rows if migrating from pre-production database
DELETE FROM github_accounts
WHERE access_token IS NULL
   OR access_token = 'ghp_demo_token_mock'
   OR (access_token NOT LIKE 'enc:v1:%' AND length(access_token) > 0);

-- 2. Add head_sha to pull_requests and ensure uniqueness per repository
ALTER TABLE pull_requests
    ADD COLUMN IF NOT EXISTS head_sha VARCHAR(64);

ALTER TABLE pull_requests
    ALTER COLUMN title TYPE VARCHAR(512);

ALTER TABLE pull_requests
    ALTER COLUMN pr_url TYPE VARCHAR(512);

CREATE UNIQUE INDEX IF NOT EXISTS uq_pull_requests_repo_number
    ON pull_requests (repository_id, pr_number);

CREATE UNIQUE INDEX IF NOT EXISTS uq_repositories_user_full_name
    ON repositories (user_id, full_name);

CREATE UNIQUE INDEX IF NOT EXISTS uq_team_members_team_user
    ON team_members (team_id, user_id);

-- 3. Add review versioning & metadata to code_reviews
ALTER TABLE code_reviews
    ADD COLUMN IF NOT EXISTS run_number INTEGER,
    ADD COLUMN IF NOT EXISTS commit_sha VARCHAR(64),
    ADD COLUMN IF NOT EXISTS diff_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS custom_focus VARCHAR(500),
    ADD COLUMN IF NOT EXISTS warnings TEXT;

-- Backfill sequential run_number per pull_request_id for existing rows
WITH numbered AS (
    SELECT id,
           ROW_NUMBER() OVER (PARTITION BY pull_request_id ORDER BY created_at ASC, id ASC) AS rn
    FROM code_reviews
)
UPDATE code_reviews cr
SET run_number = numbered.rn
FROM numbered
WHERE cr.id = numbered.id
  AND cr.run_number IS NULL;

ALTER TABLE code_reviews
    ALTER COLUMN run_number SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_code_reviews_pr_run
    ON code_reviews (pull_request_id, run_number);

-- 4. Widen review_findings.file_path for long monorepo paths
ALTER TABLE review_findings
    ALTER COLUMN file_path TYPE VARCHAR(1024);

-- 5. Performance indexes
CREATE INDEX IF NOT EXISTS idx_repositories_user_id ON repositories (user_id);
CREATE INDEX IF NOT EXISTS idx_pull_requests_repository_id ON pull_requests (repository_id);
CREATE INDEX IF NOT EXISTS idx_code_reviews_pr_created ON code_reviews (pull_request_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_code_reviews_reviewer_created ON code_reviews (reviewer_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_review_findings_review_id ON review_findings (code_review_id);
CREATE INDEX IF NOT EXISTS idx_activities_user_timestamp ON activities (user_id, timestamp DESC);
