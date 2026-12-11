-- BizChefs One — Restrict every backup object operation to .bco archives (009)
-- Aligns read/delete policy checks with the upload/update file-type restriction.
BEGIN;

DROP POLICY IF EXISTS "Owner read own encrypted backups" ON storage.objects;
CREATE POLICY "Owner read own encrypted backups"
ON storage.objects FOR SELECT TO authenticated
USING (
    bucket_id = 'encrypted-backups'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name LIKE '%.bco'
);

DROP POLICY IF EXISTS "Owner upload own encrypted backups" ON storage.objects;
CREATE POLICY "Owner upload own encrypted backups"
ON storage.objects FOR INSERT TO authenticated
WITH CHECK (
    bucket_id = 'encrypted-backups'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name LIKE '%.bco'
);

DROP POLICY IF EXISTS "Owner update own encrypted backups" ON storage.objects;
CREATE POLICY "Owner update own encrypted backups"
ON storage.objects FOR UPDATE TO authenticated
USING (
    bucket_id = 'encrypted-backups'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name LIKE '%.bco'
)
WITH CHECK (
    bucket_id = 'encrypted-backups'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name LIKE '%.bco'
);

DROP POLICY IF EXISTS "Owner delete own encrypted backups" ON storage.objects;
CREATE POLICY "Owner delete own encrypted backups"
ON storage.objects FOR DELETE TO authenticated
USING (
    bucket_id = 'encrypted-backups'
    AND (storage.foldername(name))[1] = auth.uid()::text
    AND name LIKE '%.bco'
);

COMMIT;
