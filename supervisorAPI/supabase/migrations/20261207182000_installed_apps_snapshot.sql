CREATE OR REPLACE FUNCTION public.replace_installed_apps_snapshot(
  p_user_id uuid,
  p_device_id uuid,
  p_installed_apps jsonb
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

  IF p_installed_apps IS NULL OR jsonb_typeof(p_installed_apps) <> 'array' THEN
    RAISE EXCEPTION 'p_installed_apps must be a JSON array';
  END IF;

  PERFORM pg_advisory_xact_lock(
    hashtextextended(p_user_id::text || ':' || p_device_id::text, 0)
  );

  DELETE FROM public.installed_apps
  WHERE user_id = p_user_id
    AND device_id = p_device_id;

  INSERT INTO public.installed_apps (
    user_id,
    device_id,
    client_record_id,
    "packageName",
    "appName",
    "versionName",
    "isSystemApp",
    "firstSeen",
    "lastSeen"
  )
  SELECT
    p_user_id,
    p_device_id,
    snapshot."packageName",
    snapshot."packageName",
    snapshot."appName",
    snapshot."versionName",
    snapshot."isSystemApp",
    snapshot."firstSeen",
    snapshot."lastSeen"
  FROM jsonb_to_recordset(p_installed_apps) AS snapshot(
    "packageName" text,
    "appName" text,
    "versionName" text,
    "isSystemApp" boolean,
    "firstSeen" bigint,
    "lastSeen" bigint
  );

  GET DIAGNOSTICS inserted_count = ROW_COUNT;
  RETURN inserted_count;
END;
$$;

REVOKE ALL ON FUNCTION public.replace_installed_apps_snapshot(
  uuid,
  uuid,
  jsonb
) FROM PUBLIC, anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.replace_installed_apps_snapshot(
  uuid,
  uuid,
  jsonb
) TO service_role;
