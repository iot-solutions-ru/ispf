import { describe, expect, it } from "vitest";
import type { DataRecord, DataSchema } from "../../types";
import { splitScheduleActionPair } from "./scheduleActionSave";

const schema: DataSchema = { name: "text", fields: [{ name: "value", type: "STRING" }] };

function text(value: string): DataRecord {
  return { schema, rows: [{ value }] };
}

describe("splitScheduleActionPair", () => {
  it("pulls both action fields into one pair and leaves the other writes", () => {
    const split = splitScheduleActionPair([
      { name: "actionJson", value: text('{"pointId":"cmd"}') },
      { name: "enabled", value: text("true") },
      { name: "actionType", value: text("write_point") },
    ]);

    expect(split.rest.map((write) => write.name)).toEqual(["enabled"]);
    expect(split.pair).toEqual({
      actionType: "write_point",
      actionJson: '{"pointId":"cmd"}',
    });
  });

  it("leaves a single action field as an ordinary write", () => {
    const writes = [
      { name: "actionJson", value: text("{}") },
      { name: "intervalMs", value: text("60000") },
    ];
    expect(splitScheduleActionPair(writes)).toEqual({ rest: writes, pair: null });
  });
});
