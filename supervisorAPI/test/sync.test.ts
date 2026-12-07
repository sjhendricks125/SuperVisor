import assert from "node:assert/strict";
import test from "node:test";
import { createClient } from "@supabase/supabase-js";
import { createApp } from "../src/app.js";
import { serverConfigFromEnvironment } from "../src/config.js";
import type { SyncRequest, SyncSummary } from "../src/contracts.js";
import type { Database } from "../src/database.js";
import {
  createDeviceCredential,
  hashDeviceCredential,
} from "../src/device-auth.js";
import { mapSyncRows } from "../src/sync-mapping.js";
import {
  AuthServiceError,
  DatabaseReadinessError,
  SupabaseSyncStore,
  SyncWriteError,
  type SyncStore,
} from "../src/sync-store.js";

const deviceId = "4e1b5b5e-6888-4ed1-bf6d-93b1f74016f8";

const emptyRequest: SyncRequest = {
  deviceId,
  locationPings: [],
  batteryPings: [],
  installedApps: [],
  appChangeEvents: [],
  messageNotificationLogs: [],
};

const emptySummary: SyncSummary = {
  contacts: 0,
  locationPings: 0,
  batteryPings: 0,
  installedApps: 0,
  appChangeEvents: 0,
  messageNotificationLogs: 0,
};

function createStore(overrides: Partial<SyncStore> = {}): SyncStore {
  return {
    checkReadiness: async () => {},
    authenticate: async (token) => (token === "valid-token" ? "user-123" : null),
    enrollDevice: async (_userId, deviceId) => ({
      credential: "new-device-credential",
      enrollment: {
        enrollmentId: "enrollment-123",
        userId: "user-123",
        deviceId,
        displayName: null,
        status: "active",
        createdAt: "2026-01-01T00:00:00.000Z",
        updatedAt: "2026-01-01T00:00:00.000Z",
        lastSeenAt: null,
        revokedAt: null,
      },
    }),
    authenticateDevice: async (authenticatedDeviceId, credential) =>
      authenticatedDeviceId === deviceId && credential === "valid-credential"
        ? {
            state: "authorized",
            principal: {
              enrollmentId: "enrollment-123",
              userId: "user-123",
              deviceId,
            },
          }
        : { state: "invalid" },
    listDevices: async () => [],
    revokeDevice: async () => true,
    upload: async () => emptySummary,
    ...overrides,
  };
}

test("health endpoint reports process liveness", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({ method: "GET", url: "/health" });
    assert.equal(response.statusCode, 200);
    assert.deepEqual(response.json(), { status: "ok" });
  } finally {
    await app.close();
  }
});

test("readiness reports database availability without leaking errors", async () => {
  const readyApp = createApp(createStore(), { logger: false });
  const unavailableApp = createApp(
    createStore({
      checkReadiness: async () => {
        throw new DatabaseReadinessError({
          cause: new Error("sensitive database detail"),
        });
      },
    }),
    { logger: false },
  );

  try {
    const readyResponse = await readyApp.inject({
      method: "GET",
      url: "/ready",
    });
    assert.equal(readyResponse.statusCode, 200);
    assert.deepEqual(readyResponse.json(), { status: "ready" });

    const unavailableResponse = await unavailableApp.inject({
      method: "GET",
      url: "/ready",
    });
    assert.equal(unavailableResponse.statusCode, 503);
    assert.deepEqual(unavailableResponse.json(), { status: "not_ready" });
    assert.equal(unavailableResponse.body.includes("sensitive"), false);
  } finally {
    await Promise.all([readyApp.close(), unavailableApp.close()]);
  }
});

test("Supabase readiness calls the database readiness function", async () => {
  const requests: string[] = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "server-only-test-key",
    {
      global: {
        fetch: async (input) => {
          requests.push(input instanceof Request ? input.url : String(input));
          return new Response("true", {
            status: 200,
            headers: { "Content-Type": "application/json" },
          });
        },
      },
    },
  );

  await new SupabaseSyncStore(client).checkReadiness();
  assert.equal(requests.length, 1);
  assert.equal(
    new URL(requests[0] ?? "").pathname,
    "/rest/v1/rpc/api_database_ready",
  );
});

test("server configuration rejects missing or unsafe database settings", () => {
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        SUPABASE_SERVICE_ROLE_KEY: "server-key",
      }),
    /SUPABASE_URL/,
  );
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        SUPABASE_URL: "https://example.supabase.co",
      }),
    /SUPABASE_SERVICE_ROLE_KEY/,
  );
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        SUPABASE_URL: "http://127.0.0.1:54321",
        SUPABASE_SERVICE_ROLE_KEY: "server-key",
        NODE_ENV: "production",
      }),
    /HTTPS/,
  );
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        SUPABASE_URL: "not-a-url",
        SUPABASE_SERVICE_ROLE_KEY: "server-key",
      }),
    /valid HTTP or HTTPS URL/,
  );
});

test("server configuration validates deployment and approval settings", () => {
  const validEnvironment = {
    SUPABASE_URL: "https://example.supabase.co/",
    SUPABASE_SERVICE_ROLE_KEY: "server-key",
    HOST: "127.0.0.1",
    PORT: "3000",
    NODE_ENV: "development",
    DEVICE_ENROLLMENT_AUTO_APPROVE: "true",
  };
  assert.deepEqual(serverConfigFromEnvironment(validEnvironment), {
    supabaseUrl: "https://example.supabase.co",
    supabaseServiceRoleKey: "server-key",
    host: "127.0.0.1",
    port: 3000,
    autoApproveEnrollment: true,
  });

  assert.throws(
    () =>
      serverConfigFromEnvironment({
        ...validEnvironment,
        PORT: "3.5",
      }),
    /PORT/,
  );
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        ...validEnvironment,
        HOST: "https://api.example.test",
      }),
    /HOST/,
  );
  assert.throws(
    () =>
      serverConfigFromEnvironment({
        ...validEnvironment,
        NODE_ENV: "production",
      }),
    /requires NODE_ENV=development or test/,
  );
});

test("device credentials are random 256-bit values hashed for storage", () => {
  const first = createDeviceCredential();
  const second = createDeviceCredential();

  assert.notEqual(first, second);
  assert.equal(Buffer.from(first, "base64url").length, 32);
  assert.match(hashDeviceCredential(first), /^[a-f0-9]{64}$/);
  assert.notEqual(hashDeviceCredential(first), first);
  assert.equal(
    hashDeviceCredential(first),
    hashDeviceCredential(first),
  );
});

test("Supabase enrollment RPC receives only a credential hash", async () => {
  const requests: string[] = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input, init) => {
          const url = input instanceof Request ? input.url : String(input);
          if (new URL(url).pathname.endsWith("/rpc/enroll_device")) {
            requests.push(init?.body?.toString() ?? "");
            return new Response(
              JSON.stringify([{ id: "enrollment-123", status: "active" }]),
              { status: 200, headers: { "Content-Type": "application/json" } },
            );
          }
          return new Response(
            JSON.stringify({
              id: "enrollment-123",
              user_id: "user-123",
              device_id: deviceId,
              display_name: null,
              status: "active",
              created_at: "2026-01-01T00:00:00.000Z",
              updated_at: "2026-01-01T00:00:00.000Z",
              last_seen_at: null,
              revoked_at: null,
            }),
            { status: 200, headers: { "Content-Type": "application/json" } },
          );
        },
      },
    },
  );

  const result = await new SupabaseSyncStore(client).enrollDevice(
    "user-123",
    deviceId,
    null,
    true,
  );
  assert.equal(requests.length, 1);
  const body = JSON.parse(requests[0] ?? "{}");
  assert.equal(body.p_credential_hash, hashDeviceCredential(result.credential));
  assert.equal(JSON.stringify(body).includes(result.credential), false);
});

test("enrollment requires a Supabase user bearer token", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/devices/enroll",
      payload: { deviceId },
    });
    assert.equal(response.statusCode, 401);
  } finally {
    await app.close();
  }
});

test("enrollment returns the device credential and approval state", async () => {
  let captured:
    | {
        userId: string;
        deviceId: string;
        displayName: string | null;
        autoApprove: boolean;
      }
    | undefined;
  const store = createStore({
    enrollDevice: async (
      userId,
      enrolledDeviceId,
      displayName,
      autoApprove,
    ) => {
      captured = {
        userId,
        deviceId: enrolledDeviceId,
        displayName,
        autoApprove,
      };
      return {
        credential: "server-issued-secret",
        enrollment: {
          enrollmentId: "enrollment-456",
          userId,
          deviceId: enrolledDeviceId,
          displayName,
          status: autoApprove ? "active" : "pending",
          createdAt: "2026-01-01T00:00:00.000Z",
          updatedAt: "2026-01-01T00:00:00.000Z",
          lastSeenAt: null,
          revokedAt: null,
        },
      };
    },
  });
  const app = createApp(store, {
    logger: false,
    autoApproveEnrollment: true,
  });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/devices/enroll",
      headers: { authorization: "Bearer valid-token" },
      payload: {
        deviceId,
        displayName: "Test phone",
      },
    });
    assert.equal(response.statusCode, 201);
    assert.deepEqual(captured, {
      userId: "user-123",
      deviceId,
      displayName: "Test phone",
      autoApprove: true,
    });
    assert.equal(response.json().credential, "server-issued-secret");
  } finally {
    await app.close();
  }
});

test("pending and revoked device credentials cannot sync", async () => {
  const states = ["pending", "revoked"] as const;
  for (const state of states) {
    const app = createApp(
      createStore({
        authenticateDevice: async () => ({ state }),
      }),
      { logger: false },
    );
    try {
      const response = await app.inject({
        method: "POST",
        url: "/api/v1/sync",
        headers: { authorization: "Device valid-credential" },
        payload: emptyRequest,
      });
      assert.equal(response.statusCode, 403);
      assert.deepEqual(response.json(), {
        error: `enrollment_${state}`,
      });
    } finally {
      await app.close();
    }
  }
});

test("device listing and revocation require the owning Supabase user", async () => {
  let listedUserId: string | undefined;
  let revoked:
    | { userId: string; deviceId: string }
    | undefined;
  const app = createApp(
    createStore({
      listDevices: async (userId) => {
        listedUserId = userId;
        return [];
      },
      revokeDevice: async (userId, revokedDeviceId) => {
        revoked = { userId, deviceId: revokedDeviceId };
        return true;
      },
    }),
    { logger: false },
  );
  try {
    const listResponse = await app.inject({
      method: "GET",
      url: "/api/v1/devices",
      headers: { authorization: "Bearer valid-token" },
    });
    assert.equal(listResponse.statusCode, 200);
    assert.equal(listedUserId, "user-123");
    assert.deepEqual(listResponse.json(), { devices: [] });

    const revokeResponse = await app.inject({
      method: "DELETE",
      url: `/api/v1/devices/${deviceId}`,
      headers: { authorization: "Bearer valid-token" },
    });
    assert.equal(revokeResponse.statusCode, 204);
    assert.deepEqual(revoked, { userId: "user-123", deviceId });
  } finally {
    await app.close();
  }
});

test("sync requires a valid device credential", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      payload: emptyRequest,
    });
    assert.equal(response.statusCode, 401);
    assert.deepEqual(response.json(), { error: "unauthorized" });
  } finally {
    await app.close();
  }
});

test("sync authenticates first and returns accepted row counts", async () => {
  let uploadedUserId: string | undefined;
  let uploadedRequest: SyncRequest | undefined;
  const summary: SyncSummary = {
    ...emptySummary,
    locationPings: 1,
  };
  const request: SyncRequest = {
    ...emptyRequest,
    locationPings: [
      {
        id: 8,
        timestamp: 1_700_000_000_000,
        latitude: null,
        longitude: -71.1,
        altitude: null,
        accuracyRadius: null,
        signalQuality: "good",
        status: "ok",
        isSynced: false,
      },
    ],
  };
  const store = createStore({
    upload: async (userId, body) => {
      uploadedUserId = userId;
      uploadedRequest = body;
      return summary;
    },
  });
  const app = createApp(store, { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: request,
    });
    assert.equal(response.statusCode, 200);
    assert.deepEqual(response.json(), { deviceId, accepted: summary });
    assert.equal(uploadedUserId, "user-123");
    assert.deepEqual(uploadedRequest, request);
  } finally {
    await app.close();
  }
});

test("sync rejects requests over the total row limit", async () => {
  let uploadCalled = false;
  const request: SyncRequest = {
    ...emptyRequest,
    locationPings: Array.from({ length: 500 }, (_, index) => ({
      id: index + 1,
      timestamp: 1_700_000_000_000,
      latitude: null,
      longitude: null,
      altitude: null,
      accuracyRadius: null,
      signalQuality: "good",
      status: "ok",
    })),
    batteryPings: Array.from({ length: 500 }, (_, index) => ({
      id: index + 1,
      timestamp: 1_700_000_000_000,
      levelPercent: null,
      isCharging: null,
      plugType: null,
      health: null,
      temperatureCelsius: null,
      voltageMillivolts: null,
      isPowerSaveMode: null,
      levelCategory: "unknown",
      status: "ok",
    })),
    contacts: [
      {
        id: 1,
        name: "Ada Lovelace",
        phoneNumber: "5550100",
      },
    ],
  };
  const store = createStore({
    upload: async () => {
      uploadCalled = true;
      return emptySummary;
    },
  });
  const app = createApp(store, { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: request,
    });
    assert.equal(response.statusCode, 413);
    assert.deepEqual(response.json(), {
      error: "too_many_records",
      maxRows: 1_000,
    });
    assert.equal(uploadCalled, false);
  } finally {
    await app.close();
  }
});

test("sync rejects malformed client records", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: { ...emptyRequest, extraField: true },
    });
    assert.equal(response.statusCode, 400);
  } finally {
    await app.close();
  }
});

test("sync rejects contacts without a valid local record ID", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: {
        ...emptyRequest,
        contacts: [
          {
            id: 0,
            name: "Ada Lovelace",
            phoneNumber: "5550100",
          },
        ],
      },
    });
    assert.equal(response.statusCode, 400);
  } finally {
    await app.close();
  }
});

test("sync accepts nullable contact fields from the database schema", async () => {
  let uploadedRequest: SyncRequest | undefined;
  const app = createApp(
    createStore({
      upload: async (_userId, request) => {
        uploadedRequest = request;
        return { ...emptySummary, contacts: 1 };
      },
    }),
    { logger: false },
  );
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: {
        ...emptyRequest,
        contacts: [{ id: 12, name: null, phoneNumber: null }],
      },
    });
    assert.equal(response.statusCode, 200);
    assert.deepEqual(uploadedRequest?.contacts, [
      { id: 12, name: null, phoneNumber: null },
    ]);
  } finally {
    await app.close();
  }
});

test("sync rejects null contacts to avoid clearing a snapshot accidentally", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: { ...emptyRequest, contacts: null },
    });
    assert.equal(response.statusCode, 400);
  } finally {
    await app.close();
  }
});

test("sync rejects a non-UUID device ID", async () => {
  const app = createApp(createStore(), { logger: false });
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: { ...emptyRequest, deviceId: "not-a-uuid" },
    });
    assert.equal(response.statusCode, 400);
  } finally {
    await app.close();
  }
});

test("sync rejects duplicate source IDs within a dataset", async () => {
  let uploadCalled = false;
  const request: SyncRequest = {
    ...emptyRequest,
    locationPings: [
      {
        id: 8,
        timestamp: 1_700_000_000_000,
        latitude: null,
        longitude: null,
        altitude: null,
        accuracyRadius: null,
        signalQuality: "good",
        status: "ok",
      },
      {
        id: 8,
        timestamp: 1_700_000_000_001,
        latitude: null,
        longitude: null,
        altitude: null,
        accuracyRadius: null,
        signalQuality: "good",
        status: "ok",
      },
    ],
  };
  const app = createApp(
    createStore({
      upload: async () => {
        uploadCalled = true;
        return emptySummary;
      },
    }),
    { logger: false },
  );
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: request,
    });
    assert.equal(response.statusCode, 400);
    assert.deepEqual(response.json(), {
      error: "duplicate_client_record_id",
      dataset: "locationPings",
    });
    assert.equal(uploadCalled, false);
  } finally {
    await app.close();
  }
});

test("sync rejects duplicate contact IDs", async () => {
  let uploadCalled = false;
  const contact = {
    id: 12,
    name: "Ada Lovelace",
    phoneNumber: "5550100",
  };
  const app = createApp(
    createStore({
      upload: async () => {
        uploadCalled = true;
        return emptySummary;
      },
    }),
    { logger: false },
  );
  try {
    const response = await app.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: { ...emptyRequest, contacts: [contact, contact] },
    });
    assert.equal(response.statusCode, 400);
    assert.deepEqual(response.json(), {
      error: "duplicate_client_record_id",
      dataset: "contacts",
    });
    assert.equal(uploadCalled, false);
  } finally {
    await app.close();
  }
});

test("upstream failures return explicit service errors", async () => {
  const authApp = createApp(
    createStore({
      authenticateDevice: async () => {
        throw new AuthServiceError();
      },
    }),
    { logger: false },
  );
  const syncApp = createApp(
    createStore({
      upload: async () => {
        throw new SyncWriteError("contacts");
      },
    }),
    { logger: false },
  );
  try {
    const authResponse = await authApp.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: emptyRequest,
    });
    assert.equal(authResponse.statusCode, 503);
    assert.deepEqual(authResponse.json(), {
      error: "authentication_unavailable",
    });

    const syncResponse = await syncApp.inject({
      method: "POST",
      url: "/api/v1/sync",
      headers: { authorization: "Device valid-credential" },
      payload: emptyRequest,
    });
    assert.equal(syncResponse.statusCode, 502);
    assert.deepEqual(syncResponse.json(), {
      error: "sync_write_failed",
      dataset: "contacts",
      retryWholeBatchSafely: true,
    });
  } finally {
    await Promise.all([authApp.close(), syncApp.close()]);
  }
});

test("mapping uses user/device/client ids and marks pings synced", () => {
  const rows = mapSyncRows("user-123", {
    ...emptyRequest,
    contacts: [
      {
        id: 23,
        name: "Ada Lovelace",
        phoneNumber: "5550100",
      },
    ],
    batteryPings: [
      {
        id: 5,
        timestamp: 1_700_000_000_000,
        levelPercent: 80,
        isCharging: true,
        plugType: "USB",
        health: "GOOD",
        temperatureCelsius: 21.5,
        voltageMillivolts: 4_000,
        isPowerSaveMode: false,
        levelCategory: "high",
        status: "ok",
        isSynced: false,
      },
    ],
    installedApps: [
      {
        packageName: "com.example.app",
        appName: "Example",
        versionName: "1.0",
        isSystemApp: false,
        firstSeen: 1_700_000_000_000,
        lastSeen: 1_700_000_000_000,
      },
    ],
  });

  assert.deepEqual(rows.contacts[0], {
    user_id: "user-123",
    device_id: deviceId,
    client_record_id: 23,
    name: "Ada Lovelace",
    phoneNumber: "5550100",
  });
  assert.deepEqual(rows.batteryPings[0], {
    user_id: "user-123",
    device_id: deviceId,
    client_record_id: 5,
    timestamp: 1_700_000_000_000,
    levelPercent: 80,
    isCharging: true,
    plugType: "USB",
    health: "GOOD",
    temperatureCelsius: 21.5,
    voltageMillivolts: 4_000,
    isPowerSaveMode: false,
    levelCategory: "high",
    status: "ok",
    isSynced: true,
  });
  assert.equal(rows.installedApps[0]?.client_record_id, "com.example.app");
  assert.equal(rows.contacts.length, 1);
});

test("sync without contacts clears the installed-app snapshot only", async () => {
  const requests: Array<{ url: URL; body: string | null }> = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input, init) => {
          requests.push({
            url: new URL(input instanceof Request ? input.url : String(input)),
            body: typeof init?.body === "string" ? init.body : null,
          });
          return new Response(null, { status: 204 });
        },
      },
    },
  );
  const summary = await new SupabaseSyncStore(client).upload(
    "user-123",
    emptyRequest,
  );

  assert.equal(summary.contacts, 0);
  assert.equal(requests.length, 1);
  assert.equal(
    requests[0]?.url.pathname,
    "/rest/v1/rpc/replace_installed_apps_snapshot",
  );
  assert.deepEqual(JSON.parse(requests[0]?.body ?? "null"), {
    p_user_id: "user-123",
    p_device_id: deviceId,
    p_installed_apps: [],
  });
});

test("telemetry upserts use the composite idempotency keys", async () => {
  const requests: URL[] = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input) => {
          requests.push(
            new URL(input instanceof Request ? input.url : String(input)),
          );
          return new Response(null, { status: 204 });
        },
      },
    },
  );
  const request: SyncRequest = {
    ...emptyRequest,
    locationPings: [
      {
        id: 7,
        timestamp: 1_700_000_000_000,
        latitude: 1,
        longitude: 2,
        altitude: null,
        accuracyRadius: null,
        signalQuality: "good",
        status: "ok",
      },
    ],
  };

  await new SupabaseSyncStore(client).upload("user-123", request);
  await new SupabaseSyncStore(client).upload("user-123", request);

  const telemetryRequests = requests.filter(
    (url) => url.pathname === "/rest/v1/location_pings",
  );
  const installedAppRequests = requests.filter(
    (url) =>
      url.pathname === "/rest/v1/rpc/replace_installed_apps_snapshot",
  );
  assert.equal(telemetryRequests.length, 2);
  assert.equal(installedAppRequests.length, 2);
  for (const url of telemetryRequests) {
    assert.equal(url.pathname, "/rest/v1/location_pings");
    assert.equal(
      url.searchParams.get("on_conflict"),
      "user_id,device_id,client_record_id",
    );
  }
});

test("sync with empty contacts clears the snapshot through the RPC", async () => {
  const requests: Array<{
    url: string;
    method: string | null;
    body: string | null;
  }> = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input, init) => {
          requests.push({
            url: input instanceof Request ? input.url : String(input),
            method: init?.method ?? null,
            body: typeof init?.body === "string" ? init.body : null,
          });
          return new Response("0", {
            status: 200,
            headers: { "Content-Type": "application/json" },
          });
        },
      },
    },
  );
  const summary = await new SupabaseSyncStore(client).upload("user-123", {
    ...emptyRequest,
    contacts: [],
  });

  assert.equal(summary.contacts, 0);
  assert.equal(requests.length, 2);
  const request = requests.find(
    ({ url }) =>
      new URL(url).pathname === "/rest/v1/rpc/replace_contacts_snapshot",
  );
  assert.ok(request);
  assert.equal(
    new URL(request.url).pathname,
    "/rest/v1/rpc/replace_contacts_snapshot",
  );
  assert.equal(request.method, "POST");
  assert.deepEqual(JSON.parse(request.body ?? "null"), {
    p_user_id: "user-123",
    p_device_id: deviceId,
    p_contacts: [],
  });
});

test("Supabase replaces the scoped contacts snapshot through the RPC", async () => {
  const requests: Array<{
    url: string;
    method: string | null;
    body: string | null;
  }> = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input, init) => {
          requests.push({
            url: input instanceof Request ? input.url : String(input),
            method: init?.method ?? null,
            body: typeof init?.body === "string" ? init.body : null,
          });
          return new Response("1", {
            status: 200,
            headers: { "Content-Type": "application/json" },
          });
        },
      },
    },
  );
  const store = new SupabaseSyncStore(client);

  const summary = await store.upload("user-123", {
    ...emptyRequest,
    contacts: [
      {
        id: 23,
        name: "Ada Lovelace",
        phoneNumber: "5550100",
      },
    ],
  });

  assert.equal(summary.contacts, 1);
  assert.equal(requests.length, 2);
  const request = requests.find(
    ({ url }) =>
      new URL(url).pathname === "/rest/v1/rpc/replace_contacts_snapshot",
  );
  assert.ok(request);
  const url = new URL(request.url);
  assert.equal(url.pathname, "/rest/v1/rpc/replace_contacts_snapshot");
  assert.equal(request.method, "POST");
  assert.deepEqual(JSON.parse(request.body ?? "null"), {
    p_user_id: "user-123",
    p_device_id: deviceId,
    p_contacts: [
      {
        client_record_id: 23,
        name: "Ada Lovelace",
        phoneNumber: "5550100",
      },
    ],
  });
});

test("Supabase replaces the scoped installed-app snapshot through the RPC", async () => {
  const requests: Array<{
    url: string;
    body: string | null;
  }> = [];
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async (input, init) => {
          requests.push({
            url: input instanceof Request ? input.url : String(input),
            body: typeof init?.body === "string" ? init.body : null,
          });
          return new Response("1", {
            status: 200,
            headers: { "Content-Type": "application/json" },
          });
        },
      },
    },
  );

  const summary = await new SupabaseSyncStore(client).upload("user-123", {
    ...emptyRequest,
    installedApps: [
      {
        packageName: "com.example.app",
        appName: "Example",
        versionName: "1.2.3",
        isSystemApp: false,
        firstSeen: 1_700_000_000_000,
        lastSeen: 1_700_000_100_000,
      },
    ],
  });

  assert.equal(summary.installedApps, 1);
  assert.equal(requests.length, 1);
  assert.equal(
    new URL(requests[0]?.url ?? "").pathname,
    "/rest/v1/rpc/replace_installed_apps_snapshot",
  );
  assert.deepEqual(JSON.parse(requests[0]?.body ?? "null"), {
    p_user_id: "user-123",
    p_device_id: deviceId,
    p_installed_apps: [
      {
        packageName: "com.example.app",
        appName: "Example",
        versionName: "1.2.3",
        isSystemApp: false,
        firstSeen: 1_700_000_000_000,
        lastSeen: 1_700_000_100_000,
      },
    ],
  });
});

test("Supabase reports installed-app snapshot failures by dataset", async () => {
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async () =>
          new Response(JSON.stringify({ message: "RPC unavailable" }), {
            status: 500,
            headers: { "Content-Type": "application/json" },
          }),
      },
    },
  );

  await assert.rejects(
    () => new SupabaseSyncStore(client).upload("user-123", emptyRequest),
    (error: unknown) =>
      error instanceof SyncWriteError && error.dataset === "installedApps",
  );
});

test("Supabase RPC failures are reported as contact sync write errors", async () => {
  const client = createClient<Database>(
    "http://127.0.0.1:54321",
    "test-key",
    {
      global: {
        fetch: async () =>
          new Response(JSON.stringify({ message: "RPC unavailable" }), {
            status: 500,
            headers: { "Content-Type": "application/json" },
          }),
      },
    },
  );
  const store = new SupabaseSyncStore(client);

  await assert.rejects(
    () =>
      store.upload("user-123", {
        ...emptyRequest,
        contacts: [],
      }),
    (error: unknown) =>
      error instanceof SyncWriteError && error.dataset === "contacts",
  );
});
