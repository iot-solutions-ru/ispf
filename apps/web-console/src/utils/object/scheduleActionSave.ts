import type { DataRecord } from "../../types";

export interface ScheduleVariableWrite {
  name: string;
  value: DataRecord;
}

export interface ScheduleActionPair {
  actionType: string;
  actionJson: string;
}

/**
 * When both action fields change, they go out as one pair. Other fields stay
 * in their original order and are written on their own.
 */
export function splitScheduleActionPair(writes: ScheduleVariableWrite[]): {
  rest: ScheduleVariableWrite[];
  pair: ScheduleActionPair | null;
} {
  const actionType = writes.find((write) => write.name === "actionType");
  const actionJson = writes.find((write) => write.name === "actionJson");
  if (!actionType || !actionJson) {
    return { rest: writes, pair: null };
  }
  return {
    rest: writes.filter((write) => write.name !== "actionType" && write.name !== "actionJson"),
    pair: {
      actionType: String(actionType.value.rows[0]?.value ?? ""),
      actionJson: String(actionJson.value.rows[0]?.value ?? ""),
    },
  };
}
