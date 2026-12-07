import Fastify, {
  type FastifyReply,
  type FastifyRequest,
} from "fastify";
import type { TypeBoxTypeProvider } from "@fastify/type-provider-typebox";
import {
  DeviceEnrollmentRequestSchema,
  MAX_SYNC_ROWS_PER_REQUEST,
  SyncRequestSchema,
} from "./contracts.js";
import type {
  SyncDataset,
  SyncRequest,
} from "./contracts.js";
import type { SyncStore } from "./sync-store.js";
import {
  AuthServiceError,
  DatabaseReadinessError,
  SyncWriteError,
} from "./sync-store.js";

const BODY_LIMIT_BYTES = 1_048_576;

function findDuplicateDataset(request: SyncRequest): SyncDataset | null {
  const recordIds: Array<[SyncDataset, Array<number | string>]> = [
    ["locationPings", request.locationPings.map(({ id }) => id)],
    ["batteryPings", request.batteryPings.map(({ id }) => id)],
    ["installedApps", request.installedApps.map(({ packageName }) => packageName)],
    ["appChangeEvents", request.appChangeEvents.map(({ id }) => id)],
    [
      "messageNotificationLogs",
      request.messageNotificationLogs.map(({ id }) => id),
    ],
    ["contacts", (request.contacts ?? []).map(({ id }) => id)],
  ];

  return (
    recordIds.find(([, ids]) => new Set(ids).size !== ids.length)?.[0] ?? null
  );
}

export function createApp(
  syncStore: SyncStore,
  options: { logger?: boolean; autoApproveEnrollment?: boolean } = {},
) {
  const app = Fastify({
    logger: options.logger ?? true,
    bodyLimit: BODY_LIMIT_BYTES,
    ajv: {
      customOptions: {
        coerceTypes: false,
        removeAdditional: false,
        useDefaults: false,
      },
    },
  }).withTypeProvider<TypeBoxTypeProvider>();

  app.get("/health", async () => ({ status: "ok" }));

  app.get("/ready", async (request, reply) => {
    try {
      await syncStore.checkReadiness();
      return { status: "ready" };
    } catch (error) {
      if (!(error instanceof DatabaseReadinessError)) {
        throw error;
      }
      request.log.error("Database readiness check failed");
      return reply.code(503).send({ status: "not_ready" });
    }
  });

  app.post(
    "/api/v1/devices/enroll",
    { schema: { body: DeviceEnrollmentRequestSchema } },
    async (request, reply) => {
      const userId = await authenticateSupabaseUser(
        syncStore,
        request,
        reply,
      );
      if (!userId) {
        return;
      }

      try {
        const { enrollment, credential } = await syncStore.enrollDevice(
          userId,
          request.body.deviceId,
          request.body.displayName ?? null,
          options.autoApproveEnrollment ?? false,
        );
        return reply.code(enrollment.status === "active" ? 201 : 202).send({
          enrollment,
          credential,
        });
      } catch (error) {
        if (!(error instanceof AuthServiceError)) {
          throw error;
        }
        request.log.error({ err: error }, "Device enrollment failed");
        return reply.code(503).send({ error: "enrollment_unavailable" });
      }
    },
  );

  app.get("/api/v1/devices", async (request, reply) => {
    const userId = await authenticateSupabaseUser(syncStore, request, reply);
    if (!userId) {
      return;
    }

    try {
      return reply.send({ devices: await syncStore.listDevices(userId) });
    } catch (error) {
      if (!(error instanceof AuthServiceError)) {
        throw error;
      }
      request.log.error({ err: error }, "Device listing failed");
      return reply.code(503).send({ error: "device_service_unavailable" });
    }
  });

  app.delete("/api/v1/devices/:deviceId", async (request, reply) => {
    const userId = await authenticateSupabaseUser(syncStore, request, reply);
    if (!userId) {
      return;
    }

    const { deviceId } = request.params as { deviceId: string };
    if (!isUuid(deviceId)) {
      return reply.code(400).send({ error: "invalid_device_id" });
    }

    try {
      if (!(await syncStore.revokeDevice(userId, deviceId))) {
        return reply.code(404).send({ error: "device_not_found" });
      }
      return reply.code(204).send();
    } catch (error) {
      if (!(error instanceof AuthServiceError)) {
        throw error;
      }
      request.log.error({ err: error }, "Device revocation failed");
      return reply.code(503).send({ error: "device_service_unavailable" });
    }
  });

  app.post(
    "/api/v1/sync",
    { schema: { body: SyncRequestSchema } },
    async (request, reply) => {
      const credential = /^Device ([^\s]+)$/i.exec(
        request.headers.authorization ?? "",
      )?.[1];
      if (!credential) {
        return reply.code(401).send({ error: "unauthorized" });
      }

      let authentication;
      try {
        authentication = await syncStore.authenticateDevice(
          request.body.deviceId,
          credential,
        );
      } catch (error) {
        if (!(error instanceof AuthServiceError)) {
          throw error;
        }
        request.log.error({ err: error }, "Supabase authentication failed");
        return reply.code(503).send({ error: "authentication_unavailable" });
      }

      if (authentication.state === "invalid") {
        return reply.code(401).send({ error: "unauthorized" });
      }
      if (authentication.state === "pending") {
        return reply.code(403).send({ error: "enrollment_pending" });
      }
      if (authentication.state === "revoked") {
        return reply.code(403).send({ error: "enrollment_revoked" });
      }

      const totalRows =
        request.body.locationPings.length +
        request.body.batteryPings.length +
        request.body.installedApps.length +
        request.body.appChangeEvents.length +
        request.body.messageNotificationLogs.length +
        (request.body.contacts?.length ?? 0);
      if (totalRows > MAX_SYNC_ROWS_PER_REQUEST) {
        return reply.code(413).send({
          error: "too_many_records",
          maxRows: MAX_SYNC_ROWS_PER_REQUEST,
        });
      }

      const duplicateDataset = findDuplicateDataset(request.body);
      if (duplicateDataset) {
        return reply.code(400).send({
          error: "duplicate_client_record_id",
          dataset: duplicateDataset,
        });
      }

      try {
        const accepted = await syncStore.upload(
          authentication.principal.userId,
          request.body,
        );
        return reply.send({ deviceId: request.body.deviceId, accepted });
      } catch (error) {
        if (!(error instanceof SyncWriteError)) {
          throw error;
        }
        request.log.error(
          { err: error, dataset: error.dataset },
          "Supabase sync write failed",
        );
        return reply.code(502).send({
          error: "sync_write_failed",
          dataset: error.dataset,
          retryWholeBatchSafely: true,
        });
      }
    },
  );

  return app;
}

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

function isUuid(value: string): boolean {
  return UUID_PATTERN.test(value);
}

async function authenticateSupabaseUser(
  syncStore: SyncStore,
  request: FastifyRequest,
  reply: FastifyReply,
): Promise<string | null> {
  const accessToken = /^Bearer ([^\s]+)$/i.exec(
    request.headers.authorization ?? "",
  )?.[1];
  if (!accessToken) {
    await reply.code(401).send({ error: "unauthorized" });
    return null;
  }

  try {
    const userId = await syncStore.authenticate(accessToken);
    if (!userId) {
      await reply.code(401).send({ error: "unauthorized" });
      return null;
    }
    return userId;
  } catch (error) {
    if (!(error instanceof AuthServiceError)) {
      throw error;
    }
    request.log.error({ err: error }, "Supabase authentication failed");
    await reply.code(503).send({ error: "authentication_unavailable" });
    return null;
  }
}
