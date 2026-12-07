ALTER TABLE public.device_enrollments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.location_pings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.battery_pings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.installed_apps ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_change_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.message_notification_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.contacts ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.device_enrollments
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.location_pings
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.battery_pings
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.installed_apps
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.app_change_events
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.message_notification_logs
  FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON TABLE public.contacts
  FROM PUBLIC, anon, authenticated, service_role;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.device_enrollments
  TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.location_pings
  TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.battery_pings
  TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.installed_apps
  TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.app_change_events
  TO service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.message_notification_logs
  TO service_role;
GRANT SELECT, INSERT, DELETE ON TABLE public.contacts TO service_role;

CREATE OR REPLACE FUNCTION public.enroll_device(
  p_user_id uuid,
  p_device_id uuid,
  p_display_name text,
  p_credential_hash text,
  p_auto_approve boolean
)
RETURNS TABLE(id uuid, status text)
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF p_user_id IS NULL OR p_device_id IS NULL OR p_credential_hash IS NULL THEN
    RAISE EXCEPTION 'Enrollment inputs are required';
  END IF;

  IF length(p_credential_hash) <> 64 THEN
    RAISE EXCEPTION 'Credential hash must be a SHA-256 hex digest';
  END IF;

  PERFORM pg_advisory_xact_lock(
    hashtextextended(p_device_id::text, 0)
  );

  UPDATE public.device_enrollments AS enrollment
  SET
    status = 'revoked',
    updated_at = now(),
    revoked_at = now()
  WHERE enrollment.device_id = p_device_id
    AND enrollment.user_id <> p_user_id
    AND enrollment.status <> 'revoked';

  RETURN QUERY
  INSERT INTO public.device_enrollments AS enrollment (
    user_id,
    device_id,
    display_name,
    credential_hash,
    status
  )
  VALUES (
    p_user_id,
    p_device_id,
    p_display_name,
    p_credential_hash,
    CASE WHEN p_auto_approve THEN 'active' ELSE 'pending' END
  )
  ON CONFLICT (user_id, device_id) DO UPDATE
  SET
    display_name = EXCLUDED.display_name,
    credential_hash = EXCLUDED.credential_hash,
    status = EXCLUDED.status,
    updated_at = now(),
    last_seen_at = NULL,
    revoked_at = NULL
  RETURNING
    enrollment.id,
    enrollment.status;
END;
$$;

REVOKE ALL ON FUNCTION public.enroll_device(uuid, uuid, text, text, boolean)
  FROM PUBLIC, anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.enroll_device(uuid, uuid, text, text, boolean)
  TO service_role;

CREATE OR REPLACE FUNCTION public.api_database_ready()
RETURNS boolean
LANGUAGE sql
STABLE
SET search_path = ''
AS $$
  SELECT bool_and(
    to_regclass(format('public.%I', expected_table)) IS NOT NULL
  )
  FROM unnest(ARRAY[
    'location_pings',
    'battery_pings',
    'installed_apps',
    'app_change_events',
    'message_notification_logs',
    'contacts',
    'device_enrollments'
  ]) AS expected_table;
$$;

REVOKE ALL ON FUNCTION public.api_database_ready()
  FROM PUBLIC, anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.api_database_ready() TO service_role;
