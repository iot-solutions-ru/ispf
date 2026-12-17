import type { DriverMetadata } from "../types/drivers";

export function defaultDriverConfiguration(
  driver: DriverMetadata | undefined
): Record<string, string> {
  if (!driver?.configurationSchema) {
    return {};
  }
  return { ...driver.configurationSchema };
}

export function formatDriverConfigJson(driver: DriverMetadata | undefined): string {
  return JSON.stringify(defaultDriverConfiguration(driver), null, 2);
}

/** Configuration edited in the create-device dialog. Nested values are stored as JSON text. */
export function parseDriverConfigJson(text: string): Record<string, string> {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    throw new Error("invalid");
  }
  if (parsed == null || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("invalid");
  }
  const configuration: Record<string, string> = {};
  for (const [key, value] of Object.entries(parsed as Record<string, unknown>)) {
    if (!key.trim()) {
      continue;
    }
    if (value == null) {
      configuration[key] = "";
    } else if (typeof value === "string" || typeof value === "number" || typeof value === "boolean") {
      configuration[key] = String(value);
    } else {
      configuration[key] = JSON.stringify(value);
    }
  }
  return configuration;
}

export function sameDriverConfig(left: string, right: string) {
  try {
    const a = parseDriverConfigJson(left);
    const b = parseDriverConfigJson(right);
    return Object.keys(a).length === Object.keys(b).length &&
      Object.keys(a).every(key => Object.hasOwn(b, key) && a[key] === b[key]);
  } catch {
    return false;
  }
}

export function validPollInterval(_driverId: string, value: number | null): value is number {
  return value !== null && Number.isSafeInteger(value)
    && value >= 1 && value <= 2147483647;
}

export function driverConnectionState(result: import("../types/drivers").DriverRuntimeStatus) {
  if (result.status === "STOPPED") return "stopped";
  if (result.status === "ERROR" || result.lastError) return "error";
  return result.connected && result.status === "RUNNING" ? "connected" : "disconnected";
}
