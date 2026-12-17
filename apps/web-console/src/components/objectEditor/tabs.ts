import {
  isQueryCatalogDefinition,
  isQueryCatalogEntry,
} from "../../utils/ui/queryPath";

export type ObjectEditorTab =
  | "general"
  | "federation"
  | "driver"
  | "haystack"
  | "brick"
  | "deploy"
  | "export"
  | "access"
  | "variables"
  | "computations"
  | "events"
  | "functions"
  | "history"
  | "simulation";

export const OBJECT_EDITOR_TABS: readonly ObjectEditorTab[] = [
  "general",
  "federation",
  "driver",
  "haystack",
  "brick",
  "deploy",
  "export",
  "access",
  "variables",
  "computations",
  "events",
  "functions",
  "history",
  "simulation",
] as const;

export type ObjectEditorTabVisibility = {
  path: string;
  canManage: boolean;
  canManageAcl: boolean;
  objectType?: string;
  hasHaystackMetadata: boolean;
  hasBrickMetadata: boolean;
  /** True when an INSTANCE or SINGLETON blueprint is attached (twin / hub hosts). */
  hasInstanceOrSingletonAttachment?: boolean;
};

/** Objects that can host twin / sim context (CUSTOM hubs, INSTANCE twins, SIM_MODEL). */
export function canHostSimContext(ctx: Pick<ObjectEditorTabVisibility, "path" | "objectType" | "hasInstanceOrSingletonAttachment">): boolean {
  const type = (ctx.objectType ?? "").toUpperCase();
  if (type === "DEVICE" || type === "APPLICATION") {
    return false;
  }
  if (type === "SIM_MODEL" || type === "SIM_MODELS") {
    return true;
  }
  if (ctx.path === "root.platform.sim-models" || ctx.path.startsWith("root.platform.sim-models.")) {
    return true;
  }
  // INSTANCE / SINGLETON blueprint hosts are CUSTOM in the tree; also accept literal type names.
  if (type === "INSTANCE" || type === "SINGLETON") {
    return true;
  }
  if (type === "CUSTOM") {
    return true;
  }
  return Boolean(ctx.hasInstanceOrSingletonAttachment);
}

/** Registry: which inspector tabs are available for the current object. */
export function visibleObjectEditorTabs(ctx: ObjectEditorTabVisibility): ObjectEditorTab[] {
  const isRootPath = ctx.path === "root";
  const isDevice = ctx.objectType === "DEVICE";
  const isApplication = ctx.objectType === "APPLICATION";
  const showFederation = ctx.canManage && !isRootPath;
  const showAccess = ctx.canManageAcl && !isDevice && !isApplication;

  const list: ObjectEditorTab[] = ["general"];
  if (showFederation) {
    list.push("federation");
  }
  if (isDevice) {
    list.push("driver");
    if (ctx.hasHaystackMetadata) {
      list.push("haystack");
    }
    if (ctx.hasBrickMetadata) {
      list.push("brick");
    }
  }
  if (isApplication) {
    list.push("deploy");
  }
  if (ctx.canManage && ctx.path.startsWith("root.platform")) {
    list.push("export");
  }
  if (showAccess) {
    list.push("access");
  }
  if (isQueryCatalogEntry(ctx.path, ctx.objectType)) {
    if (isQueryCatalogDefinition(ctx.path)) {
      list.push("functions");
    }
    list.push("history");
    return list;
  }
  list.push("variables", "computations", "events", "functions", "history");
  if (canHostSimContext(ctx)) {
    list.push("simulation");
  }
  return list;
}
