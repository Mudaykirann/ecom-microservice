-- Step 1: Add nullable first so existing rows don't fail the migration.
ALTER TABLE orders
    ADD COLUMN owner_subject VARCHAR(255);

-- Index for user-scoped queries ("my orders").
CREATE INDEX idx_orders_owner_subject ON orders (owner_subject);

-- Step 2 (only after deciding how legacy rows are handled):
-- Option A: If you have no existing rows or have backfilled legitimate subjects,
-- enforce NOT NULL in a follow-up migration (e.g., V4__enforce_owner_subject_not_null.sql):
-- ALTER TABLE orders ALTER COLUMN owner_subject SET NOT NULL;
--
-- Option B: Keep NULL for pre-auth/legacy rows and filter/authorize accordingly
-- (e.g., allow admins/support to inspect NULL rows, reject non-owners).