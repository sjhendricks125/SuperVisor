CREATE TABLE IF NOT EXISTS public.device_enrollments (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  device_id uuid NOT NULL,
  display_name text,
  credential_hash text NOT NULL CHECK (length(credential_hash) = 64),
  status text NOT NULL CHECK (status IN ('pending', 'active', 'revoked')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz,
  revoked_at timestamptz,
  CONSTRAINT device_enrollments_user_device_key UNIQUE (user_id, device_id),
  CONSTRAINT device_enrollments_credential_hash_key UNIQUE (credential_hash)
);

CREATE INDEX IF NOT EXISTS device_enrollments_credential_hash_idx
  ON public.device_enrollments (credential_hash);

ALTER TABLE public.device_enrollments ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.device_enrollments
  FROM PUBLIC, anon, authenticated, service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.device_enrollments
  TO service_role;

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
