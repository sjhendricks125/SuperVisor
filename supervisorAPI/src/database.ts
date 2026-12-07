import type { SyncRequest } from "./contracts.js";

type Json =
  | string
  | number
  | boolean
  | null
  | { [key: string]: Json | undefined }
  | Json[];

type Table<Row, Insert> = {
  Row: Row;
  Insert: Insert;
  Update: Partial<Insert>;
  Relationships: [];
};

type LocationPing = SyncRequest["locationPings"][number];
type BatteryPing = SyncRequest["batteryPings"][number];
type InstalledApp = SyncRequest["installedApps"][number];
type AppChangeEvent = SyncRequest["appChangeEvents"][number];
type MessageNotificationLog =
  SyncRequest["messageNotificationLogs"][number];
type Contact = NonNullable<SyncRequest["contacts"]>[number];

type SyncKeyRow<ClientRecordId extends string | number> = {
  user_id: string | null;
  device_id: string | null;
  client_record_id: ClientRecordId | null;
};

type SyncKeyInsert<ClientRecordId extends string | number> = {
  user_id?: string | null;
  device_id?: string | null;
  client_record_id?: ClientRecordId | null;
};

type LocationPingRow = Omit<LocationPing, "id" | "isSynced"> &
  SyncKeyRow<number> & {
    id: number;
    isSynced: boolean;
  };
type LocationPingInsert = Omit<
  LocationPingRow,
  "id" | "user_id" | "device_id" | "client_record_id"
> &
  SyncKeyInsert<number> & { id?: number };

type BatteryPingRow = Omit<BatteryPing, "id" | "isSynced"> &
  SyncKeyRow<number> & {
    id: number;
    isSynced: boolean;
  };
type BatteryPingInsert = Omit<
  BatteryPingRow,
  "id" | "user_id" | "device_id" | "client_record_id"
> &
  SyncKeyInsert<number> & { id?: number };

type InstalledAppRow = InstalledApp & SyncKeyRow<string>;
type InstalledAppInsert = InstalledApp & SyncKeyInsert<string>;

type AppChangeEventRow = AppChangeEvent & SyncKeyRow<number>;
type AppChangeEventInsert = Omit<
  AppChangeEventRow,
  "id" | "user_id" | "device_id" | "client_record_id"
> &
  SyncKeyInsert<number> & { id?: number };

type MessageNotificationLogRow = Omit<MessageNotificationLog, "id"> &
  SyncKeyRow<number> & {
    id: number;
  };
type MessageNotificationLogInsert = Omit<
  MessageNotificationLogRow,
  "id" | "user_id" | "device_id" | "client_record_id"
> &
  SyncKeyInsert<number> & { id?: number };

type ContactRow = Omit<Contact, "id" | "name" | "phoneNumber"> & {
  id: number;
  name: string | null;
  phoneNumber: string | null;
  user_id: string | null;
  device_id: string | null;
  client_record_id: number | null;
};

type ContactInsert = Omit<Contact, "id" | "name" | "phoneNumber"> & {
  id?: number;
  name?: string | null;
  phoneNumber?: string | null;
  user_id?: string | null;
  device_id?: string | null;
  client_record_id?: number | null;
};

type DeviceEnrollmentRow = {
  id: string;
  user_id: string;
  device_id: string;
  display_name: string | null;
  credential_hash: string;
  status: "pending" | "active" | "revoked";
  created_at: string;
  updated_at: string;
  last_seen_at: string | null;
  revoked_at: string | null;
};

type DeviceEnrollmentInsert = Omit<
  DeviceEnrollmentRow,
  "id" | "created_at" | "updated_at" | "last_seen_at" | "revoked_at"
> & {
  id?: string;
  created_at?: string;
  updated_at?: string;
  last_seen_at?: string | null;
  revoked_at?: string | null;
};

export interface Database {
  public: {
    Tables: {
      device_enrollments: Table<
        DeviceEnrollmentRow,
        DeviceEnrollmentInsert
      >;
      /** Replaced through the transaction-safe snapshot RPC. */
      contacts: Table<ContactRow, ContactInsert>;
      /** Requires a unique composite sync-key index. */
      location_pings: Table<
        LocationPingRow,
        LocationPingInsert
      >;
      /** Requires a unique composite sync-key index. */
      battery_pings: Table<
        BatteryPingRow,
        BatteryPingInsert
      >;
      /** client_record_id is text and uses a unique composite sync-key index. */
      installed_apps: Table<InstalledAppRow, InstalledAppInsert>;
      /** Requires a unique composite sync-key index. */
      app_change_events: Table<
        AppChangeEventRow,
        AppChangeEventInsert
      >;
      /** Requires a unique composite sync-key index. */
      message_notification_logs: Table<
        MessageNotificationLogRow,
        MessageNotificationLogInsert
      >;
    };
    Views: Record<string, never>;
    Functions: {
      api_database_ready: {
        Args: Record<string, never>;
        Returns: boolean;
      };
      replace_contacts_snapshot: {
        Args: {
          p_user_id: string;
          p_device_id: string;
          p_contacts: Json;
        };
        Returns: number;
      };
      replace_installed_apps_snapshot: {
        Args: {
          p_user_id: string;
          p_device_id: string;
          p_installed_apps: Json;
        };
        Returns: number;
      };
      enroll_device: {
        Args: {
          p_user_id: string;
          p_device_id: string;
          p_display_name: string | null;
          p_credential_hash: string;
          p_auto_approve: boolean;
        };
        Returns: {
          id: string;
          status: "pending" | "active" | "revoked";
        }[];
      };
    };
    Enums: Record<string, never>;
    CompositeTypes: Record<string, never>;
  };
}
