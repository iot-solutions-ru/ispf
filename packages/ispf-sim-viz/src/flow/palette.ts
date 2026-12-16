/**
 * Block types accepted by SimModelValidator.KNOWN_BLOCKS — keep in sync for Flow palette.
 * Used by the editor to add nodes without inventing unknown block types.
 */
export const BLOCK_PALETTE: readonly string[] = [
  "Source",
  "Sink",
  "Enter",
  "Exit",
  "Queue",
  "Delay",
  "Hold",
  "Gate",
  "Wait",
  "Signal",
  "Seize",
  "Release",
  "Service",
  "ResourcePool",
  "ResourceTask",
  "Calendar",
  "Shift",
  "SelectOutput",
  "Split",
  "Combine",
  "Match",
  "Batch",
  "Unbatch",
  "Assembler",
  "Store",
  "Retrieve",
  "Inventory",
  "Event",
  "Timeout",
  "Schedule",
  "TimeMeasureStart",
  "TimeMeasureEnd",
  "Statistics",
  "Custom",
  "MoveTo",
  "Transporter",
] as const;

export function isKnownBlockType(type: string): boolean {
  return (BLOCK_PALETTE as readonly string[]).includes(type);
}

/** Allocate a unique block id not present in {@code existingIds}. */
export function nextBlockId(prefix: string, existingIds: Iterable<string>): string {
  const taken = new Set(existingIds);
  const base = prefix && prefix.trim() ? prefix.trim() : "block";
  if (!taken.has(base)) {
    return base;
  }
  let i = 2;
  while (taken.has(`${base}_${i}`)) {
    i += 1;
  }
  return `${base}_${i}`;
}
