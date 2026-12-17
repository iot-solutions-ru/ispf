import type { ActiveOperatorAlarm } from "../../types/operatorAlarmBar";
import type { FunctionInvokeBatchResult } from "../../api";

export function canAcknowledge(alarm: ActiveOperatorAlarm) {
  return !alarm.hideAcknowledge && (!alarm.ackRequired || Boolean(alarm.acknowledgeFunction));
}

export function acknowledgementResults(alarms: ActiveOperatorAlarm[], results: FunctionInvokeBatchResult[]) {
  const confirmed = new Set<string>();
  const failed: string[] = [];
  alarms.forEach((alarm, index) => {
    const result = results[index];
    if (result?.ok && result.path === alarm.event.objectPath && result.name === alarm.acknowledgeFunction) {
      confirmed.add(alarm.id);
    } else {
      failed.push(alarm.title);
    }
  });
  return { confirmed, failed };
}
