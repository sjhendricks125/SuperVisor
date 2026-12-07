import { isIP } from "node:net";

export interface ServerConfig {
  supabaseUrl: string;
  supabaseServiceRoleKey: string;
  host: string;
  port: number;
  autoApproveEnrollment: boolean;
}

function requiredEnvironmentVariable(
  environment: NodeJS.ProcessEnv,
  name: string,
): string {
  const value = environment[name]?.trim();
  if (!value) {
    throw new Error(`Missing required environment variable: ${name}`);
  }
  return value;
}

function supabaseUrlFromEnvironment(
  environment: NodeJS.ProcessEnv,
): string {
  const rawUrl = requiredEnvironmentVariable(environment, "SUPABASE_URL");
  let url: URL;
  try {
    url = new URL(rawUrl);
  } catch {
    throw new Error("SUPABASE_URL must be a valid HTTP or HTTPS URL");
  }

  if (
    (url.protocol !== "http:" && url.protocol !== "https:") ||
    url.username ||
    url.password ||
    url.search ||
    url.hash ||
    url.pathname !== "/"
  ) {
    throw new Error(
      "SUPABASE_URL must be an HTTP or HTTPS origin without credentials, query, or path",
    );
  }
  if (environment.NODE_ENV === "production" && url.protocol !== "https:") {
    throw new Error("SUPABASE_URL must use HTTPS in production");
  }

  return url.origin;
}

function hostFromEnvironment(environment: NodeJS.ProcessEnv): string {
  const host = (environment.HOST ?? "127.0.0.1").trim();
  const isHostname =
    host.length <= 253 &&
    /^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)*[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/.test(
      host,
    );
  if (!host || (!isHostname && isIP(host) === 0)) {
    throw new Error("HOST must be a valid hostname or IP address");
  }
  return host;
}

function portFromEnvironment(environment: NodeJS.ProcessEnv): number {
  const rawPort = environment.PORT ?? "3000";
  if (!/^\d+$/.test(rawPort)) {
    throw new Error("PORT must be an integer between 1 and 65535");
  }
  const port = Number(rawPort);
  if (!Number.isInteger(port) || port < 1 || port > 65_535) {
    throw new Error("PORT must be an integer between 1 and 65535");
  }
  return port;
}

export function serverConfigFromEnvironment(
  environment: NodeJS.ProcessEnv = process.env,
): ServerConfig {
  const rawAutoApprove =
    environment.DEVICE_ENROLLMENT_AUTO_APPROVE ?? "false";
  if (rawAutoApprove !== "true" && rawAutoApprove !== "false") {
    throw new Error("DEVICE_ENROLLMENT_AUTO_APPROVE must be true or false");
  }
  if (
    rawAutoApprove === "true" &&
    environment.NODE_ENV !== "development" &&
    environment.NODE_ENV !== "test"
  ) {
    throw new Error(
      "DEVICE_ENROLLMENT_AUTO_APPROVE requires NODE_ENV=development or test",
    );
  }

  return {
    supabaseUrl: supabaseUrlFromEnvironment(environment),
    supabaseServiceRoleKey: requiredEnvironmentVariable(
      environment,
      "SUPABASE_SERVICE_ROLE_KEY",
    ),
    host: hostFromEnvironment(environment),
    port: portFromEnvironment(environment),
    autoApproveEnrollment: rawAutoApprove === "true",
  };
}
