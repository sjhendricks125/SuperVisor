-- Preserve nullable legacy rows. These indexes enforce idempotent API upserts
-- for populated sync keys; PostgreSQL permits multiple rows with NULL keys.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM public.location_pings
    WHERE user_id IS NOT NULL
      AND device_id IS NOT NULL
      AND client_record_id IS NOT NULL
    GROUP BY user_id, device_id, client_record_id
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot add sync key index to public.location_pings: duplicate non-NULL (user_id, device_id, client_record_id) values exist. Reconcile duplicates before rerunning; no rows were changed';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM public.battery_pings
    WHERE user_id IS NOT NULL
      AND device_id IS NOT NULL
      AND client_record_id IS NOT NULL
    GROUP BY user_id, device_id, client_record_id
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot add sync key index to public.battery_pings: duplicate non-NULL (user_id, device_id, client_record_id) values exist. Reconcile duplicates before rerunning; no rows were changed';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM public.installed_apps
    WHERE user_id IS NOT NULL
      AND device_id IS NOT NULL
      AND client_record_id IS NOT NULL
    GROUP BY user_id, device_id, client_record_id
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot add sync key index to public.installed_apps: duplicate non-NULL (user_id, device_id, client_record_id) values exist. Reconcile duplicates before rerunning; no rows were changed';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM public.app_change_events
    WHERE user_id IS NOT NULL
      AND device_id IS NOT NULL
      AND client_record_id IS NOT NULL
    GROUP BY user_id, device_id, client_record_id
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot add sync key index to public.app_change_events: duplicate non-NULL (user_id, device_id, client_record_id) values exist. Reconcile duplicates before rerunning; no rows were changed';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM public.message_notification_logs
    WHERE user_id IS NOT NULL
      AND device_id IS NOT NULL
      AND client_record_id IS NOT NULL
    GROUP BY user_id, device_id, client_record_id
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot add sync key index to public.message_notification_logs: duplicate non-NULL (user_id, device_id, client_record_id) values exist. Reconcile duplicates before rerunning; no rows were changed';
  END IF;
END;
$$;

CREATE UNIQUE INDEX IF NOT EXISTS location_pings_user_device_client_record_id_key
  ON public.location_pings (user_id, device_id, client_record_id);
CREATE UNIQUE INDEX IF NOT EXISTS battery_pings_user_device_client_record_id_key
  ON public.battery_pings (user_id, device_id, client_record_id);
CREATE UNIQUE INDEX IF NOT EXISTS installed_apps_user_device_client_record_id_key
  ON public.installed_apps (user_id, device_id, client_record_id);
CREATE UNIQUE INDEX IF NOT EXISTS app_change_events_user_device_client_record_id_key
  ON public.app_change_events (user_id, device_id, client_record_id);
CREATE UNIQUE INDEX IF NOT EXISTS message_notification_logs_user_device_client_record_id_key
  ON public.message_notification_logs (user_id, device_id, client_record_id);

CREATE INDEX IF NOT EXISTS contacts_user_device_idx
  ON public.contacts (user_id, device_id);

ALTER TABLE public.contacts ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.contacts
  FROM PUBLIC, anon, authenticated, service_role;
GRANT SELECT, INSERT, DELETE ON TABLE public.contacts TO service_role;

CREATE OR REPLACE FUNCTION public.replace_contacts_snapshot(
  p_user_id uuid,
  p_device_id uuid,
  p_contacts jsonb
)
RETURNS integer
LANGUAGE plpgsql
SET search_path = ''
AS $$
DECLARE
  inserted_count integer;
BEGIN
  IF p_user_id IS NULL OR p_device_id IS NULL THEN
    RAISE EXCEPTION 'p_user_id and p_device_id are required';
  END IF;

  IF p_contacts IS NULL OR jsonb_typeof(p_contacts) <> 'array' THEN
    RAISE EXCEPTION 'p_contacts must be a JSON array';
  END IF;

  PERFORM pg_advisory_xact_lock(
    hashtextextended(p_user_id::text || ':' || p_device_id::text, 0)
  );

  DELETE FROM public.contacts
  WHERE user_id = p_user_id
    AND device_id = p_device_id;

  INSERT INTO public.contacts (
    user_id,
    device_id,
    client_record_id,
    name,
    "phoneNumber"
  )
  SELECT
    p_user_id,
    p_device_id,
    snapshot.client_record_id,
    snapshot.name,
    snapshot."phoneNumber"
  FROM jsonb_to_recordset(p_contacts) AS snapshot(
    client_record_id bigint,
    name text,
    "phoneNumber" text
  );

  GET DIAGNOSTICS inserted_count = ROW_COUNT;
  RETURN inserted_count;
END;
$$;

REVOKE ALL ON FUNCTION public.replace_contacts_snapshot(uuid, uuid, jsonb)
  FROM PUBLIC, anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.replace_contacts_snapshot(uuid, uuid, jsonb)
  TO service_role;
