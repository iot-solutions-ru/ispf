import { getAuthHeaders } from "../auth/session";

export interface PlatformAppSchedule {
  scheduleId: string;
  appId: string;
  enabled: boolean;
  intervalMs: number;
  actionType?: string;
  actionJson?: string;
  lastError?: string;
}

export interface UpsertPlatformAppSchedulePayload {
  scheduleId: string;
  appId: string;
  enabled: boolean;
  intervalMs: number;
  action: {
    type: string;
    json: string;
  };
}

export async function fetchPlatformAppSchedules(): Promise<PlatformAppSchedule[]> {
  const response = await fetch("/api/v1/schedules", { headers: getAuthHeaders() });
  if (!response.ok) {
    const text = await response.text();
    throw new Error(text || `Schedules list failed: ${response.status}`);
  }
  const rows = (await response.json()) as Array<Record<string, unknown>>;
  return rows.map(row => {
    // The schedule endpoint returns JDBC column labels, including uppercase labels on some databases.
    const fields = Object.fromEntries(Object.entries(row).map(([key, value]) => [key.replaceAll("_", "").toLowerCase(), value]));
    return {
      scheduleId: String(fields.scheduleid ?? ""),
      appId: String(fields.appid ?? ""),
      enabled: [true, 1, "1", "true"].includes(fields.enabled as string | number | boolean),
      intervalMs: Number(fields.intervalms ?? 0),
      actionType: fields.actiontype != null ? String(fields.actiontype) : undefined,
      actionJson: fields.actionjson != null ? String(fields.actionjson) : undefined,
      lastError: fields.lasterror ? String(fields.lasterror) : undefined,
    };
  });
}

export async function upsertPlatformAppSchedule(
  payload: UpsertPlatformAppSchedulePayload
): Promise<{ scheduleId: string; status: string }> {
  const response = await fetch("/api/v1/schedules", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...getAuthHeaders(),
    },
    body: JSON.stringify(payload),
  });
  if (!response.ok) {
    const text = await response.text();
    throw new Error(text || `Schedule upsert failed: ${response.status}`);
  }
  return response.json() as Promise<{ scheduleId: string; status: string }>;
}
