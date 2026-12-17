import { describe, expect, it } from "vitest";
import { driverConnectionState, sameDriverConfig, parseDriverConfigJson, validPollInterval } from "./driverDefaults";

describe("parseDriverConfigJson", () => {
  it("keeps string values and stringifies nested JSON", () => {
    const parsed = parseDriverConfigJson(`{
      "host": "127.0.0.1",
      "port": 9090,
      "subscribeText": "{\\"op\\":\\"subscribe\\"}"
    }`);
    expect(parsed.host).toBe("127.0.0.1");
    expect(parsed.port).toBe("9090");
    expect(parsed.subscribeText).toBe('{"op":"subscribe"}');
  });

  it("rejects text that is not an object", () => {
    expect(() => parseDriverConfigJson("[]")).toThrow("invalid");
    expect(() => parseDriverConfigJson("{")).toThrow("invalid");
  });
});

describe("device setup", () => {
  it("compares normalized persisted bindings", () => {
    expect(sameDriverConfig('{"port":502,"tls":true}', '{"tls":"true","port":"502"}')).toBe(true);
    expect(sameDriverConfig("[", "{}")).toBe(false);
  });

  it("checks positive intervals and the server integer limit", () => {
    expect(validPollInterval("websocket", 1)).toBe(true);
    expect(validPollInterval("virtual", 499)).toBe(true);
    expect(validPollInterval("virtual", 500)).toBe(true);
    for (const value of [null, 0, 500.5, 2147483648]) expect(validPollInterval("virtual", value)).toBe(false);
  });

  it("requires a running connected driver without a runtime error", () => {
    const status = { driverId: "virtual", devicePath: "test", connected: true,
      pollIntervalMs: 1000, status: "RUNNING", lastError: null };
    expect(driverConnectionState(status)).toBe("connected");
    expect(driverConnectionState({ ...status, status: "STOPPED" })).toBe("stopped");
    expect(driverConnectionState({ ...status, status: "ERROR" })).toBe("error");
    expect(driverConnectionState({ ...status, connected: false })).toBe("disconnected");
    expect(driverConnectionState({ ...status, lastError: "timeout" })).toBe("error");
  });
});
