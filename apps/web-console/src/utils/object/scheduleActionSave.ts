import type { DataRecord } from "../../types";
import { cloneRecord, setFieldValue } from "../ui/record";

export interface ScheduleVariableWrite {
  name: string;
  value: DataRecord;
}

/**
 * A schedule save that changes both action fields must not send actionJson first.
 * Blank the payload, write the type, then write the payload. Other fields stay
 * in their original order and are written before the pair.
 */
export function orderScheduleVariableWrites(writes: ScheduleVariableWrite[]): ScheduleVariableWrite[] {
  const actionType = writes.find((write) => write.name === "actionType");
  const actionJson = writes.find((write) => write.name === "actionJson");
  if (!actionType || !actionJson) {
    return writes;
  }
  const rest = writes.filter((write) => write.name !== "actionType" && write.name !== "actionJson");
  const blank = setFieldValue(cloneRecord(actionJson.value), "value", "{}");
  return [
    ...rest,
    { name: "actionJson", value: blank },
    actionType,
    actionJson,
  ];
}
