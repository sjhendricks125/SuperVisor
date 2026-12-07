import { createHash, randomBytes } from "node:crypto";

const DEVICE_CREDENTIAL_BYTES = 32;

export function createDeviceCredential(): string {
  return randomBytes(DEVICE_CREDENTIAL_BYTES).toString("base64url");
}

export function hashDeviceCredential(credential: string): string {
  return createHash("sha256").update(credential, "utf8").digest("hex");
}

export type DeviceEnrollmentStatus = "pending" | "active" | "revoked";

export interface DevicePrincipal {
  enrollmentId: string;
  userId: string;
  deviceId: string;
}

export interface DeviceEnrollment {
  enrollmentId: string;
  userId: string;
  deviceId: string;
  displayName: string | null;
  status: DeviceEnrollmentStatus;
  createdAt: string;
  updatedAt: string;
  lastSeenAt: string | null;
  revokedAt: string | null;
}

export type DeviceAuthentication =
  | { state: "authorized"; principal: DevicePrincipal }
  | { state: "pending" }
  | { state: "revoked" }
  | { state: "invalid" };
