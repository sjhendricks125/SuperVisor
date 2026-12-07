import "dotenv/config";
import { createClient } from "@supabase/supabase-js";
import { createApp } from "./app.js";
import { serverConfigFromEnvironment } from "./config.js";
import type { Database } from "./database.js";
import { SupabaseSyncStore } from "./sync-store.js";

const config = serverConfigFromEnvironment();

const supabase = createClient<Database>(
  config.supabaseUrl,
  config.supabaseServiceRoleKey,
  {
    auth: {
      autoRefreshToken: false,
      persistSession: false,
    },
  },
);

const app = createApp(new SupabaseSyncStore(supabase), {
  autoApproveEnrollment: config.autoApproveEnrollment,
});

try {
  await app.listen({
    host: config.host,
    port: config.port,
  });
} catch (error) {
  app.log.error({ err: error }, "API startup failed");
  process.exitCode = 1;
}
