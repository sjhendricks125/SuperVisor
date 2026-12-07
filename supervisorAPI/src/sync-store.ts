import type { SupabaseClient } from "@supabase/supabase-js";
import type {
  SyncDataset,
  SyncRequest,
  SyncSummary,
} from "./contracts.js";
import type { Database } from "./database.js";
import type {
  DeviceAuthentication,
  DeviceEnrollment,
} from "./device-auth.js";
import { mapSyncRows, summarizeSyncRows } from "./sync-mapping.js";

export interface SyncStore {
  checkReadiness(): Promise<void>;
  authenticate(accessToken: string): Promise<string | null>;
  enrollDevice(
    userId: string,
    deviceId: string,
    displayName: string | null,
    autoApprove: boolean,
  ): Promise<{
    enrollment: DeviceEnrollment;
    credential: string;
  }>;
  authenticateDevice(
    deviceId: string,
    credential: string,
  ): Promise<DeviceAuthentication>;
  listDevices(userId: string): Promise<DeviceEnrollment[]>;
  revokeDevice(userId: string, deviceId: string): Promise<boolean>;
  upload(userId: string, request: SyncRequest): Promise<SyncSummary>;
}

export class AuthServiceError extends Error {
  constructor(options?: ErrorOptions) {
    super("Supabase authentication is unavailable", options);
    this.name = "AuthServiceError";
  }
}

export class DatabaseReadinessError extends Error {
  constructor(options?: ErrorOptions) {
    super("Supabase database is not ready", options);
    this.name = "DatabaseReadinessError";
  }
}

export class SyncWriteError extends Error {
  constructor(
    readonly dataset: SyncDataset,
    options?: ErrorOptions,
  ) {
    super(`Supabase write failed for ${dataset}`, options);
    this.name = "SyncWriteError";
  }
}

export class SupabaseSyncStore implements SyncStore {
  constructor(private readonly client: SupabaseClient<Database>) {}

  async checkReadiness(): Promise<void> {
    try {
      const { data, error } = await this.client.rpc("api_database_ready");
      if (error || data !== true) {
        throw new DatabaseReadinessError({
          cause: error ?? new Error("Required database schema is unavailable"),
        });
      }
    } catch (error) {
      if (error instanceof DatabaseReadinessError) {
        throw error;
      }
      throw new DatabaseReadinessError({ cause: error });
    }
  }

  async authenticate(accessToken: string): Promise<string | null> {
    try {
      const { data, error } = await this.client.auth.getUser(accessToken);
      if (error) {
        if (error.status === 400 || error.status === 401 || error.status === 403) {
          return null;
        }

        throw new AuthServiceError({ cause: error });
      }

      return data.user?.id ?? null;
    } catch (error) {
      if (error instanceof AuthServiceError) {
        throw error;
      }

      throw new AuthServiceError({ cause: error });
    }
  }

  async enrollDevice(
    userId: string,
    deviceId: string,
    displayName: string | null,
    autoApprove: boolean,
  ): Promise<{ enrollment: DeviceEnrollment; credential: string }> {
    const { createDeviceCredential, hashDeviceCredential } = await import(
      "./device-auth.js"
    );
    const credential = createDeviceCredential();
    const { data, error } = await this.client.rpc("enroll_device", {
      p_user_id: userId,
      p_device_id: deviceId,
      p_display_name: displayName,
      p_credential_hash: hashDeviceCredential(credential),
      p_auto_approve: autoApprove,
    });
    if (error || !data?.[0]) {
      throw new AuthServiceError({
        cause: error ?? new Error("No enrollment row"),
      });
    }

    const result = await this.client
      .from("device_enrollments")
      .select(
        "id,user_id,device_id,display_name,status,created_at,updated_at,last_seen_at,revoked_at",
      )
      .eq("id", data[0].id)
      .single();
    if (result.error || !result.data) {
      throw new AuthServiceError({
        cause: result.error ?? new Error("Enrollment row unavailable"),
      });
    }

    return {
      credential,
      enrollment: mapEnrollment(result.data),
    };
  }

  async authenticateDevice(
    deviceId: string,
    credential: string,
  ): Promise<DeviceAuthentication> {
    const { hashDeviceCredential } = await import("./device-auth.js");
    try {
      const { data, error } = await this.client
        .from("device_enrollments")
        .select("id,user_id,device_id,status")
        .eq("device_id", deviceId)
        .eq("credential_hash", hashDeviceCredential(credential))
        .maybeSingle();
      if (error) {
        throw new AuthServiceError({ cause: error });
      }
      if (!data) {
        return { state: "invalid" };
      }
      if (data.status === "pending") {
        return { state: "pending" };
      }
      if (data.status === "revoked") {
        return { state: "revoked" };
      }

      const now = new Date().toISOString();
      const touch = await this.client
        .from("device_enrollments")
        .update({ last_seen_at: now, updated_at: now })
        .eq("id", data.id)
        .eq("status", "active")
        .select("id")
        .maybeSingle();
      if (touch.error) {
        throw new AuthServiceError({ cause: touch.error });
      }
      if (!touch.data) {
        return { state: "revoked" };
      }

      return {
        state: "authorized",
        principal: {
          enrollmentId: data.id,
          userId: data.user_id,
          deviceId: data.device_id,
        },
      };
    } catch (error) {
      if (error instanceof AuthServiceError) {
        throw error;
      }
      throw new AuthServiceError({ cause: error });
    }
  }

  async listDevices(userId: string): Promise<DeviceEnrollment[]> {
    const { data, error } = await this.client
      .from("device_enrollments")
      .select(
        "id,user_id,device_id,display_name,status,created_at,updated_at,last_seen_at,revoked_at",
      )
      .eq("user_id", userId)
      .order("created_at", { ascending: false });
    if (error) {
      throw new AuthServiceError({ cause: error });
    }
    return (data ?? []).map(mapEnrollment);
  }

  async revokeDevice(userId: string, deviceId: string): Promise<boolean> {
    const now = new Date().toISOString();
    const { data, error } = await this.client
      .from("device_enrollments")
      .update({
        status: "revoked",
        revoked_at: now,
        updated_at: now,
      })
      .eq("user_id", userId)
      .eq("device_id", deviceId)
      .select("id");
    if (error) {
      throw new AuthServiceError({ cause: error });
    }
    return (data?.length ?? 0) > 0;
  }

  async upload(userId: string, request: SyncRequest): Promise<SyncSummary> {
    const rows = mapSyncRows(userId, request);

    if (request.contacts !== undefined) {
      await this.write(
        "contacts",
        this.client.rpc("replace_contacts_snapshot", {
          p_user_id: userId,
          p_device_id: request.deviceId,
          p_contacts: rows.contacts.map(
            ({ client_record_id, name, phoneNumber }) => ({
              client_record_id,
              name,
              phoneNumber,
            }),
          ),
        }),
      );
    }
    if (rows.locationPings.length > 0) {
      await this.write(
        "locationPings",
        this.client.from("location_pings").upsert(rows.locationPings, {
          onConflict: "user_id,device_id,client_record_id",
        }),
      );
    }
    if (rows.batteryPings.length > 0) {
      await this.write(
        "batteryPings",
        this.client.from("battery_pings").upsert(rows.batteryPings, {
          onConflict: "user_id,device_id,client_record_id",
        }),
      );
    }
    await this.write(
      "installedApps",
      this.client.rpc("replace_installed_apps_snapshot", {
        p_user_id: userId,
        p_device_id: request.deviceId,
        p_installed_apps: rows.installedApps.map(
          ({
            packageName,
            appName,
            versionName,
            isSystemApp,
            firstSeen,
            lastSeen,
          }) => ({
            packageName,
            appName,
            versionName,
            isSystemApp,
            firstSeen,
            lastSeen,
          }),
        ),
      }),
    );
    if (rows.appChangeEvents.length > 0) {
      await this.write(
        "appChangeEvents",
        this.client.from("app_change_events").upsert(rows.appChangeEvents, {
          onConflict: "user_id,device_id,client_record_id",
        }),
      );
    }
    if (rows.messageNotificationLogs.length > 0) {
      await this.write(
        "messageNotificationLogs",
        this.client.from("message_notification_logs").upsert(
          rows.messageNotificationLogs,
          { onConflict: "user_id,device_id,client_record_id" },
        ),
      );
    }

    return summarizeSyncRows(rows);
  }

  private async write(
    dataset: SyncDataset,
    query: PromiseLike<{ error: { message: string } | null }>,
  ): Promise<void> {
    try {
      const { error } = await query;
      if (error) {
        throw error;
      }
    } catch (error) {
      throw new SyncWriteError(dataset, { cause: error });
    }
  }
}

function mapEnrollment(row: {
  id: string;
  user_id: string;
  device_id: string;
  display_name: string | null;
  status: "pending" | "active" | "revoked";
  created_at: string;
  updated_at: string;
  last_seen_at: string | null;
  revoked_at: string | null;
}): DeviceEnrollment {
  return {
    enrollmentId: row.id,
    userId: row.user_id,
    deviceId: row.device_id,
    displayName: row.display_name,
    status: row.status,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    lastSeenAt: row.last_seen_at,
    revokedAt: row.revoked_at,
  };
}
