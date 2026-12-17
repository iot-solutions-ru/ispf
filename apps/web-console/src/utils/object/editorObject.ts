import { isBlueprintsPath } from "../../types/blueprints";
import type { ObjectType } from "../../types";
import { isApplicationObjectPath } from "../platform/applicationPath";
import {
  isApplicationSqlCatalogLeaf,
  isPlatformSqlObjectPath,
} from "../platform/platformSqlPath";

/** Objects edited in a dedicated builder (dashboard / report / workflow / model / platform SQL). */
export function isSpecializedEditorObject(
  path: string,
  type?: ObjectType,
  templateId?: string | null,
): boolean {
  // Bundle/catalog VISUAL_GROUP nodes sit under data-sources.* etc.; path heuristics must not
  // treat them as DATA_SOURCE / report / … editors — Explorer shows a child list instead.
  if (type === "VISUAL_GROUP") {
    return false;
  }
  if (
    type === "DASHBOARD"
    || type === "REPORT"
    || type === "WORKFLOW"
    || type === "BLUEPRINT"
    || type === "DATA_SOURCE"
    || type === "MIGRATION"
    || type === "BINDING"
    || type === "SCHEDULE"
    || type === "MIMIC"
    || type === "SIM_MODEL"
    || (type === "APPLICATION" && isApplicationObjectPath(path))
  ) {
    return true;
  }
  if (
    templateId === "report-v1"
    || templateId === "dashboard-v1"
    || templateId === "workflow-v1"
    || templateId === "data-source-v1"
    || templateId === "migration-v1"
    || templateId === "sql-binding-v1"
    || templateId === "schedule-v1"
    || templateId === "mimic-v1"
    || templateId === "sim-model-v1"
  ) {
    return true;
  }
  if (isBlueprintsPath(path)) {
    return true;
  }
  // Path heuristics only while type is still unknown (lazy tree). A known type that is not
  // specialized above (DEVICE, VISUAL_GROUP, CUSTOM, …) must not open by path alone.
  if (type != null) {
    return false;
  }
  return (
    path.startsWith("root.platform.reports.")
    || path.startsWith("root.platform.dashboards.")
    || path.startsWith("root.platform.workflows.")
    || path.startsWith("root.platform.mimics.")
    || path.startsWith("root.platform.sim-models.")
    || isPlatformSqlObjectPath(path)
  );
}

export function resolveEditorObjectType(
  path: string,
  type?: ObjectType,
  templateId?: string | null,
): ObjectType | undefined {
  if (type === "VISUAL_GROUP") {
    return type;
  }
  if (
    type === "DASHBOARD"
    || type === "REPORT"
    || type === "WORKFLOW"
    || type === "BLUEPRINT"
    || type === "DATA_SOURCE"
    || type === "MIGRATION"
    || type === "BINDING"
    || type === "SCHEDULE"
    || type === "MIMIC"
    || type === "SIM_MODEL"
    || (type === "APPLICATION" && isApplicationObjectPath(path))
  ) {
    return type;
  }
  if (templateId === "report-v1") return "REPORT";
  if (templateId === "dashboard-v1") return "DASHBOARD";
  if (templateId === "workflow-v1") return "WORKFLOW";
  if (templateId === "data-source-v1") return "DATA_SOURCE";
  if (templateId === "migration-v1") return "MIGRATION";
  if (templateId === "sql-binding-v1") return "BINDING";
  if (templateId === "schedule-v1") return "SCHEDULE";
  if (templateId === "mimic-v1") return "MIMIC";
  if (templateId === "sim-model-v1") return "SIM_MODEL";
  if (isBlueprintsPath(path)) return "BLUEPRINT";
  if (type != null) {
    return type;
  }
  if (path.startsWith("root.platform.reports.")) return "REPORT";
  if (path.startsWith("root.platform.dashboards.")) return "DASHBOARD";
  if (path.startsWith("root.platform.workflows.")) return "WORKFLOW";
  if (path.startsWith("root.platform.mimics.")) return "MIMIC";
  if (path.startsWith("root.platform.sim-models.")) return "SIM_MODEL";
  if (path.startsWith("root.platform.data-sources.")) return "DATA_SOURCE";
  if (path.startsWith("root.platform.migrations.")) return "MIGRATION";
  if (path.startsWith("root.platform.bindings.")) return "BINDING";
  if (path.startsWith("root.platform.schedules.")) return "SCHEDULE";
  if (isApplicationSqlCatalogLeaf(path)) {
    if (path.includes(".bindings.")) return "BINDING";
    if (path.includes(".migrations.")) return "MIGRATION";
    if (path.includes(".schedules.")) return "SCHEDULE";
  }
  return type;
}
