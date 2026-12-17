export interface PlatformInfo {
  name: string;
  shortName: string;
  version: string;
  environment?: string;
  timestamp: string;
  javaVersion?: string;
  springBootVersion?: string;
  capabilities: string[];
  federationSecretsKeyConfigured?: boolean;
  federationSecretsKeySource?: "NONE" | "YAML" | "DATABASE";
  /** True only when the optional ispf-export-parquet module is on the server classpath. */
  parquetExportAvailable?: boolean;
}

export type ObjectType =
  | "ROOT"
  | "TENANT"
  | "USER"
  | "PLATFORM"
  | "DEVICES"
  | "DEVICE"
  | "DRIVER"
  | "BLUEPRINT"
  | "DASHBOARDS"
  | "DASHBOARD"
  | "WORKFLOWS"
  | "WORKFLOW"
  | "SIM_MODELS"
  | "SIM_MODEL"
  | "ALERT_RULES"
  | "ALERT"
  | "CORRELATORS"
  | "CORRELATOR"
  | "APPLICATIONS"
  | "APPLICATION"
  | "DATA_SOURCES"
  | "DATA_SOURCE"
  | "OPERATOR_APPS"
  | "SECURITY"
  | "USERS"
  | "ROLES"
  | "ROLE"
  | "REPORTS"
  | "REPORT"
  | "QUERIES"
  | "ANALYTICS"
  | "ANALYTICS_TEMPLATE"
  | "EVENT_FILTERS"
  | "EVENT_FILTER"
  | "FUNCTIONS"
  | "FUNCTION"
  | "SCHEDULES"
  | "SCHEDULE"
  | "BINDINGS"
  | "BINDING"
  | "MIGRATIONS"
  | "MIGRATION"
  | "SCREENS"
  | "SCREEN"
  | "MIMICS"
  | "MIMIC"
  | "PROCESS_PROGRAMS"
  | "PROCESS_PROGRAM"
  | "AGENT"
  | "VISUAL_GROUP"
  | "CUSTOM";

export interface ObjectSummary {
  id: string;
  path: string;
  type: ObjectType;
  displayName: string;
  description: string;
  templateId: string | null;
  iconId?: string | null;
  createdAt: string;
  sortOrder: number;
  revision?: number;
  lastChangedBy?: string | null;
  lastChangedAt?: string | null;
  variableNames: string[];
  eventNames: string[];
  federated?: boolean;
  federationPeerId?: string | null;
  federationRemotePath?: string | null;
  groupRef?: boolean;
  groupContextPath?: string | null;
  groupMemberMissing?: boolean;
  /** DEVICE lite list: driverStatus variable when driverId is configured. */
  driverStatus?: string | null;
  /** DEVICE lite list: live connected flag when status is RUNNING. */
  driverConnected?: boolean | null;
  /** CEL/SQL binding invoke audit for this object only. */
  bindingAuditEnabled?: boolean;
  functionAuditEnabled?: boolean;
  eventJournalEnabled?: boolean;
  appliedBlueprints?: appliedBlueprintsummary[];
}

export interface appliedBlueprintsummary {
  id: string;
  name: string;
  type: "MIXIN" | "INSTANCE" | "SINGLETON";
  primary: boolean;
}

export interface DataSchema {
  name: string;
  fields: Array<{
    name: string;
    type: string;
    description?: string;
    nullable?: boolean;
    nestedSchema?: DataSchema | null;
  }>;
}

export interface DataRecord {
  schema: DataSchema;
  rows: Array<Record<string, unknown>>;
}

export interface VariableDto {
  name: string;
  value: DataRecord | null;
  /** Definition schema from the server (when exposed). */
  schema?: DataSchema | null;
  readable: boolean;
  writable: boolean;
  updatedAt: string | null;
  historyEnabled: boolean;
  historyRetentionDays: number | null;
  telemetryPublishMode?: string | null;
  historySampleMode?: string | null;
  includePreviousValueInEvent?: boolean;
  storageMode?: string | null;
  readRoles?: string[];
  writeRoles?: string[];
}

export interface BindingVariableRef {
  objectPath: string;
  variableName: string;
  /** Canonical PlatformRef slash string (ADR-0043). */
  ref?: string;
}

export interface BindingActivators {
  onStartup: boolean;
  onVariableChange: BindingVariableRef[];
  onEvent: string | null;
  /** Full event ref, e.g. root.../evt/alarm or @/evt/alarm */
  onEventRef?: string | null;
  periodicMs: number;
  /** When true, rule runs on a dedicated single-thread executor (coalesced per rule id). */
  async?: boolean;
  /** When true, rule runs when @dashboardContext changes. */
  onContextChange?: boolean;
}

export type BindingTargetKind = "variable" | "context" | "event" | "action";

export interface BindingTarget {
  kind?: BindingTargetKind | null;
  variableName?: string | null;
  field?: string | null;
  path?: string | null;
  eventName?: string | null;
  ref?: string | null;
}

export type BindingRuleKind = "reactive" | "historian";

export interface BindingFormulaLink {
  formulaRef: string;
  formulaParams?: Record<string, string> | null;
  formulaScope?: "site" | "app" | string | null;
  formulaAppId?: string | null;
}

export interface BindingRule {
  id: string;
  name?: string | null;
  enabled: boolean;
  order: number;
  kind?: BindingRuleKind | null;
  activators: BindingActivators;
  condition: string;
  expression: string;
  target: BindingTarget;
  windowBucket?: string | null;
  rollupBuckets?: string[] | null;
  formulaRef?: string | null;
  formulaParams?: Record<string, string> | null;
  formulaScope?: string | null;
  formulaAppId?: string | null;
  author?: string | null;
}

export interface FunctionDescriptor {
  name: string;
  description: string;
  inputSchema: DataSchema;
  outputSchema: DataSchema;
  sourceType?: string | null;
  sourceBody?: string | null;
  dataSourcePath?: string | null;
  version?: string | null;
  /** Empty = object INVOKE ACL only. */
  invokeRoles?: string[];
  owner?: string | null;
  runAs?: boolean;
}

export interface EventDescriptor {
  name: string;
  description: string;
  payloadSchema: DataSchema;
  level: string;
  /** Empty = object INVOKE ACL only. */
  invokeRoles?: string[];
}

export interface BlueprintOwnershipDto {
  variables: string[];
  events: string[];
  functions: string[];
  bindingRuleIds: string[];
}

export interface ObjectEditorDto {
  object: ObjectSummary;
  variables: VariableDto[];
  events: EventDescriptor[];
  functions: FunctionDescriptor[];
  ownership?: BlueprintOwnershipDto;
}

export interface EditorTab {
  id: string;
  path: string;
  title: string;
  objectType?: ObjectType;
}

export interface TreeNode {
  object: ObjectSummary;
  children: TreeNode[];
}

export interface CreateObjectPayload {
  parentPath: string;
  name: string;
  type: ObjectType;
  displayName?: string;
  description?: string;
  templateId?: string;
  autoApplyMixinBlueprints?: boolean;
  driverId?: string;
  driverPollIntervalMs?: number;
  driverConfiguration?: Record<string, string>;
  autoStartDriver?: boolean;
}

export interface UpdateObjectPayload {
  displayName?: string;
  description?: string;
  iconId?: string | null;
  bindingAuditEnabled?: boolean;
  functionAuditEnabled?: boolean;
  eventJournalEnabled?: boolean;
}
