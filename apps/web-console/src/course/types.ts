export type CourseLocale = "en" | "ru";

export type LocalizedText = Record<CourseLocale, string>;

export type CourseWorkspaceTab = "explorer" | "system" | "ai-studio";

/** Pedagogical track — groups modules in the textbook catalog. */
export type CourseTrack =
  | "start"
  | "model"
  | "compute"
  | "screens"
  | "marketplace"
  | "ops"
  | "ship";

export type CourseAction =
  | { type: "none" }
  | { type: "install-virt-cluster" }
  | { type: "open-path"; path: string }
  | { type: "open-workspace"; tab: CourseWorkspaceTab }
  | { type: "open-system-settings" }
  | { type: "open-system-tab"; tab: string }
  | { type: "open-operator"; appId?: string };

export type CourseStep = {
  id: string;
  title: LocalizedText;
  body: LocalizedText;
  hint?: LocalizedText;
  /** Primary button on this step. */
  action?: CourseAction;
  actionLabel?: LocalizedText;
  /** Allowlisted doc slug served by GET /api/v1/platform/docs/{locale}/{slug}. */
  docSlug?: string;
  docLabel?: LocalizedText;
};

export type CourseModule = {
  id: string;
  track: CourseTrack;
  title: LocalizedText;
  summary: LocalizedText;
  /** Related doc slugs shown in the module list / lesson footer. */
  docs?: string[];
  steps: CourseStep[];
};

export type CourseProgress = {
  /** Module ids the user marked complete. */
  completedModules: string[];
  /** Last opened module (for resume). */
  currentModuleId: string | null;
  /** Step index inside current module. */
  stepIndex: number;
  /** User dismissed the auto-open once. */
  dismissedAutoOpen: boolean;
};
