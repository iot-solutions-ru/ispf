import { describe, expect, it } from "vitest";
import type { DataRecord, DataSchema } from "../../types";
import { orderScheduleVariableWrites } from "./scheduleActionSave";

const schema: DataSchema = { name: "text", fields: [{ name: "value", type: "STRING" }] };

function text(value: string): DataRecord {
  return { schema, rows: [{ value }] };
}

describe("orderScheduleVariableWrites", () => {
  it("writes a blank payload, then the type, then the payload when both change", () => {
    const ordered = orderScheduleVariableWrites([
      { name: "actionJson", value: text('{"pointId":"cmd"}') },
      { name: "enabled", value: text("true") },
      { name: "actionType", value: text("write_point") },
    ]);

    expect(ordered.map((write) => write.name)).toEqual([
      "enabled",
      "actionJson",
      "actionType",
      "actionJson",
    ]);
    expect(ordered[1].value.rows[0].value).toBe("{}");
    expect(ordered[2].value.rows[0].value).toBe("write_point");
    expect(ordered[3].value.rows[0].value).toBe('{"pointId":"cmd"}');
  });

  it("leaves a single action field in place", () => {
    const writes = [
      { name: "actionJson", value: text("{}") },
      { name: "intervalMs", value: text("60000") },
    ];
    expect(orderScheduleVariableWrites(writes)).toBe(writes);
  });
});
