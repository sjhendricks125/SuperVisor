CREATE OR REPLACE FUNCTION public.api_database_ready()
RETURNS boolean
LANGUAGE sql
STABLE
SET search_path = ''
AS $$
  WITH expected(table_name, column_name) AS (
    VALUES
      ('location_pings', 'id'),
      ('location_pings', 'latitude'),
      ('location_pings', 'longitude'),
      ('location_pings', 'altitude'),
      ('location_pings', 'accuracyRadius'),
      ('location_pings', 'signalQuality'),
      ('location_pings', 'status'),
      ('location_pings', 'isSynced'),
      ('location_pings', 'timestamp'),
      ('location_pings', 'user_id'),
      ('location_pings', 'device_id'),
      ('location_pings', 'client_record_id'),
      ('battery_pings', 'id'),
      ('battery_pings', 'timestamp'),
      ('battery_pings', 'levelPercent'),
      ('battery_pings', 'isCharging'),
      ('battery_pings', 'plugType'),
      ('battery_pings', 'health'),
      ('battery_pings', 'temperatureCelsius'),
      ('battery_pings', 'voltageMillivolts'),
      ('battery_pings', 'isPowerSaveMode'),
      ('battery_pings', 'levelCategory'),
      ('battery_pings', 'status'),
      ('battery_pings', 'isSynced'),
      ('battery_pings', 'user_id'),
      ('battery_pings', 'device_id'),
      ('battery_pings', 'client_record_id'),
      ('installed_apps', 'appName'),
      ('installed_apps', 'versionName'),
      ('installed_apps', 'isSystemApp'),
      ('installed_apps', 'firstSeen'),
      ('installed_apps', 'lastSeen'),
      ('installed_apps', 'packageName'),
      ('installed_apps', 'user_id'),
      ('installed_apps', 'device_id'),
      ('installed_apps', 'client_record_id'),
      ('app_change_events', 'appName'),
      ('app_change_events', 'versionName'),
      ('app_change_events', 'isSystemApp'),
      ('app_change_events', 'timestamp'),
      ('app_change_events', 'packageName'),
      ('app_change_events', 'id'),
      ('app_change_events', 'eventType'),
      ('app_change_events', 'user_id'),
      ('app_change_events', 'device_id'),
      ('app_change_events', 'client_record_id'),
      ('message_notification_logs', 'id'),
      ('message_notification_logs', 'sender'),
      ('message_notification_logs', 'timestamp'),
      ('message_notification_logs', 'user_id'),
      ('message_notification_logs', 'device_id'),
      ('message_notification_logs', 'client_record_id'),
      ('contacts', 'id'),
      ('contacts', 'name'),
      ('contacts', 'phoneNumber'),
      ('contacts', 'user_id'),
      ('contacts', 'device_id'),
      ('contacts', 'client_record_id'),
      ('device_enrollments', 'id'),
      ('device_enrollments', 'user_id'),
      ('device_enrollments', 'device_id'),
      ('device_enrollments', 'display_name'),
      ('device_enrollments', 'credential_hash'),
      ('device_enrollments', 'status'),
      ('device_enrollments', 'created_at'),
      ('device_enrollments', 'updated_at'),
      ('device_enrollments', 'last_seen_at'),
      ('device_enrollments', 'revoked_at')
  ),
  expected_function(function_name) AS (
    VALUES
      ('enroll_device'),
      ('replace_contacts_snapshot'),
      ('replace_installed_apps_snapshot')
  )
  SELECT
    (SELECT bool_and(
      EXISTS (
        SELECT 1
        FROM pg_catalog.pg_namespace AS namespace
        JOIN pg_catalog.pg_class AS relation
          ON relation.relnamespace = namespace.oid
        JOIN pg_catalog.pg_attribute AS attribute
          ON attribute.attrelid = relation.oid
        WHERE namespace.nspname = 'public'
          AND relation.relname = expected.table_name
          AND attribute.attname = expected.column_name
          AND attribute.attnum > 0
          AND NOT attribute.attisdropped
      )
    ) FROM expected)
    AND
    (SELECT bool_and(
      EXISTS (
        SELECT 1
        FROM pg_catalog.pg_proc AS procedure
        JOIN pg_catalog.pg_namespace AS namespace
          ON namespace.oid = procedure.pronamespace
        WHERE namespace.nspname = 'public'
          AND procedure.proname = expected_function.function_name
      )
    ) FROM expected_function);
$$;

REVOKE ALL ON FUNCTION public.api_database_ready()
  FROM PUBLIC, anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.api_database_ready() TO service_role;
