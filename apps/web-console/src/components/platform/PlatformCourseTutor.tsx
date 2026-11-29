import { useMemo, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { Alert, Button, Space, Typography } from "antd";
import { useTranslation } from "react-i18next";
import { installVirtClusterPreset } from "../../api/platformPresets";
import { COURSE_MODULES } from "../../course/catalog";
import {
  docsSectionForTrack,
  modulePrimaryDocSlug,
} from "../../course/docsLibrary";
import { requestDocLibrary, requestDocOpen } from "../../course/docViewerStorage";
import { resolveCourseLocale, tCourse } from "../../course/localize";
import { COURSE_TRACK_ORDER, trackLabel } from "../../course/tracks";
import type { CourseAction, CourseModule, CourseTrack, CourseWorkspaceTab } from "../../course/types";
import { requestPersistentTab } from "../../hooks/usePersistentTab";
import ModalPortal from "../../ui/ModalPortal";
import {
  defaultFirstRunTutorPos,
  FIRST_RUN_TUTOR_POS_KEY,
  useDraggableFab,
} from "../../ui/useDraggableFab";

export type PlatformCourseTutorProps = {
  active: boolean;
  expanded: boolean;
  view: "catalog" | "lesson";
  setView: (view: "catalog" | "lesson") => void;
  modules: CourseModule[];
  currentModule: CourseModule | undefined;
  stepIndex: number;
  completedCount: number;
  completedModuleIds: string[];
  onExpand: () => void;
  onMinimize: () => void;
  onOpenModule: (moduleId: string) => void;
  onSetStepIndex: (step: number) => void;
  onCompleteModule: () => void;
  onOpenPath: (path: string) => void;
  onOpenWorkspace: (tab: CourseWorkspaceTab) => void;
  onOpenOperator: (appId: string) => void;
};

function openSystemTab(tab: string): void {
  requestPersistentTab("system", tab);
}

export default function PlatformCourseTutor({
  active,
  expanded,
  view,
  setView,
  modules,
  currentModule,
  stepIndex,
  completedCount,
  completedModuleIds,
  onExpand,
  onMinimize,
  onOpenModule,
  onSetStepIndex,
  onCompleteModule,
  onOpenPath,
  onOpenWorkspace,
  onOpenOperator,
}: PlatformCourseTutorProps) {
  const { i18n } = useTranslation();
  const locale = resolveCourseLocale(i18n.language);
  const [installError, setInstallError] = useState<string | null>(null);

  const drag = useDraggableFab(expanded, {
    storageKey: FIRST_RUN_TUTOR_POS_KEY,
    defaultPos: defaultFirstRunTutorPos,
    size: 56,
    maxDrawerWidth: 520,
  });

  const installMutation = useMutation({
    mutationFn: () =>
      installVirtClusterPreset({ wireOperatorApp: true, operatorAppId: "platform" }),
    onSuccess: (result) => {
      setInstallError(null);
      const path = result.overviewDashboard || result.folder;
      if (path) {
        onOpenWorkspace("explorer");
        onOpenPath(path);
      }
    },
    onError: (error) => setInstallError((error as Error).message),
  });

  const step = currentModule?.steps[stepIndex];
  const stepCount = currentModule?.steps.length ?? 0;
  const isLastStep = stepIndex >= stepCount - 1;

  const modulesByTrack = useMemo(() => {
    const map = new Map<CourseTrack, Array<{ module: CourseModule; index: number }>>();
    modules.forEach((module, index) => {
      const list = map.get(module.track) ?? [];
      list.push({ module, index });
      map.set(module.track, list);
    });
    return COURSE_TRACK_ORDER.map((track) => ({
      track,
      items: map.get(track) ?? [],
    })).filter((group) => group.items.length > 0);
  }, [modules]);

  const runAction = (action: CourseAction | undefined) => {
    if (!action || action.type === "none") {
      return;
    }
    if (action.type === "install-virt-cluster") {
      installMutation.mutate();
      return;
    }
    if (action.type === "open-path") {
      onOpenWorkspace("explorer");
      onOpenPath(action.path);
      return;
    }
    if (action.type === "open-workspace") {
      onOpenWorkspace(action.tab);
      return;
    }
    if (action.type === "open-system-settings") {
      openSystemTab("settings");
      onOpenWorkspace("system");
      return;
    }
    if (action.type === "open-system-tab") {
      openSystemTab(action.tab);
      onOpenWorkspace("system");
      return;
    }
    if (action.type === "open-operator") {
      onOpenOperator(action.appId?.trim() || "platform");
    }
  };

  const titles = useMemo(
    () => ({
      book: locale === "ru" ? "Учебник" : "Guide",
      progress:
        locale === "ru"
          ? `Пройдено ${completedCount} из ${COURSE_MODULES.length}`
          : `${completedCount} of ${COURSE_MODULES.length} done`,
      back: locale === "ru" ? "К списку модулей" : "Back to modules",
      next: locale === "ru" ? "Далее" : "Next",
      finishModule: locale === "ru" ? "Модуль пройден" : "Mark module done",
      minimize: locale === "ru" ? "Свернуть" : "Minimize",
      restore: locale === "ru" ? "Открыть учебник" : "Open guide",
      drag:
        locale === "ru"
          ? "Потяните кнопку «Учебник», чтобы сдвинуть окно"
          : "Drag the Guide button to move this panel",
      openLesson: locale === "ru" ? "Открыть" : "Open",
      done: locale === "ru" ? "готово" : "done",
      stepOf:
        locale === "ru"
          ? `Шаг ${stepIndex + 1} из ${stepCount}`
          : `Step ${stepIndex + 1} of ${stepCount}`,
      readDoc: locale === "ru" ? "Читать статью" : "Read article",
      moduleDocs: locale === "ru" ? "Документация" : "Docs",
      moduleDocsLong: locale === "ru" ? "Документация модуля" : "Module docs",
      trackDocs: locale === "ru" ? "Раздел" : "Section",
      platformDocs: locale === "ru" ? "Документация платформы" : "Platform docs",
      related: locale === "ru" ? "Статьи по теме" : "Related articles",
      catalogIntro:
        locale === "ru"
          ? "Модули по разделам. На шаге можно открыть живой экран консоли, свернуть учебник и вернуться. Документация открывается отдельным окном."
          : "Modules by section. Each step can open a live console screen. Docs open in a separate window.",
    }),
    [locale, completedCount, stepIndex, stepCount],
  );

  const openDoc = (slug: string) => requestDocOpen(slug);
  const openModuleDocs = (module: CourseModule) => {
    const slug = modulePrimaryDocSlug(module);
    if (slug) {
      openDoc(slug);
    }
  };
  const openTrackDocs = (track: CourseTrack) => {
    const section = docsSectionForTrack(track);
    const first = section?.entries[0]?.slug ?? "learn";
    requestDocOpen(first, { library: true, sectionId: section?.id });
  };

  if (!active) {
    return null;
  }

  const chipLabel = expanded ? titles.minimize : titles.restore;
  const chip = (
    <button
      type="button"
      className={`first-run-tutor-chip${expanded ? " open" : ""}${drag.dragging ? " dragging" : ""}`}
      style={drag.buttonStyle}
      data-testid="course-chip"
      data-ispf-drag="1"
      aria-expanded={expanded}
      aria-label={`${chipLabel}. ${titles.drag}`}
      title={`${chipLabel}. ${titles.drag}`}
      onPointerDown={drag.onPointerDown}
      onPointerMove={drag.onPointerMove}
      onPointerUp={drag.onPointerUp}
      onPointerCancel={drag.onPointerCancel}
      onClick={(event) => {
        if (drag.consumeClick(event)) {
          return;
        }
        if (expanded) {
          onMinimize();
        } else {
          onExpand();
        }
      }}
    >
      <span className="first-run-tutor-chip-grip" aria-hidden>
        ⠿
      </span>
      <span className="first-run-tutor-chip-label">{titles.book}</span>
      <span className="first-run-tutor-chip-step">
        {completedCount}/{COURSE_MODULES.length}
      </span>
    </button>
  );

  if (!expanded) {
    return <ModalPortal>{chip}</ModalPortal>;
  }

  return (
    <ModalPortal>
      {chip}
      <aside
        ref={drag.drawerRef}
        className="first-run-tutor course-tutor"
        style={drag.drawerStyle}
        data-testid="course-tutor"
        aria-label={titles.book}
      >
        <header className="first-run-tutor-head">
          <div>
            <strong>{titles.book}</strong>
            <div className="first-run-tutor-sub">
              {view === "catalog"
                ? titles.progress
                : `${tCourse(currentModule?.title ?? { en: "", ru: "" }, locale)} · ${titles.stepOf}`}
            </div>
          </div>
          <div className="first-run-tutor-head-actions">
            <Button
              type="link"
              size="small"
              onClick={() => requestDocLibrary("overview")}
              data-testid="course-platform-docs"
            >
              {titles.platformDocs}
            </Button>
            <Button type="text" size="small" onClick={onMinimize} data-testid="course-minimize">
              {titles.minimize}
            </Button>
          </div>
        </header>

        <div className="course-tutor-body">
          {view === "catalog" && (
            <div className="course-catalog">
              <div className="course-catalog-toolbar">
                <Typography.Paragraph type="secondary" className="course-catalog-intro">
                  {titles.catalogIntro}
                </Typography.Paragraph>
                <Button
                  size="small"
                  onClick={() => requestDocLibrary("overview")}
                  data-testid="course-platform-docs-body"
                >
                  {titles.platformDocs}
                </Button>
              </div>
              {modulesByTrack.map((group) => (
                <section key={group.track} className="course-track">
                  <div className="course-track-head">
                    <h3 className="course-track-title">{trackLabel(group.track, locale)}</h3>
                    <Button
                      type="link"
                      size="small"
                      onClick={() => openTrackDocs(group.track)}
                      data-testid={`course-track-docs-${group.track}`}
                    >
                      {titles.trackDocs}
                    </Button>
                  </div>
                  <ol className="course-catalog-list">
                    {group.items.map(({ module, index }) => {
                      const done = completedModuleIds.includes(module.id);
                      const primaryDoc = modulePrimaryDocSlug(module);
                      return (
                        <li key={module.id} className={done ? "done" : undefined}>
                          <div className="course-catalog-item">
                            <div className="course-catalog-copy">
                              <Typography.Text strong>
                                {index + 1}. {tCourse(module.title, locale)}
                              </Typography.Text>
                              {done && (
                                <Typography.Text type="success"> · {titles.done}</Typography.Text>
                              )}
                              <div className="course-catalog-summary">
                                {tCourse(module.summary, locale)}
                              </div>
                            </div>
                            <div className="course-catalog-actions">
                              {primaryDoc && (
                                <Button
                                  size="small"
                                  onClick={() => openModuleDocs(module)}
                                  data-testid={`course-module-docs-${module.id}`}
                                >
                                  {titles.moduleDocs}
                                </Button>
                              )}
                              <Button
                                size="small"
                                type={done ? "default" : "primary"}
                                onClick={() => onOpenModule(module.id)}
                                data-testid={`course-open-${module.id}`}
                              >
                                {titles.openLesson}
                              </Button>
                            </div>
                          </div>
                        </li>
                      );
                    })}
                  </ol>
                </section>
              ))}
            </div>
          )}

          {view === "lesson" && currentModule && step && (
            <div className="course-lesson">
              <div className="course-lesson-toolbar">
                <Button
                  type="link"
                  size="small"
                  onClick={() => setView("catalog")}
                  data-testid="course-back-catalog"
                  className="course-back-link"
                >
                  ← {titles.back}
                </Button>
                {modulePrimaryDocSlug(currentModule) && (
                  <Button
                    size="small"
                    onClick={() => openModuleDocs(currentModule)}
                    data-testid="course-lesson-module-docs"
                  >
                    {titles.moduleDocsLong}
                  </Button>
                )}
              </div>
              <div className="course-lesson-track">
                {trackLabel(currentModule.track, locale)}
              </div>
              <Typography.Title level={5} className="course-lesson-title">
                {tCourse(step.title, locale)}
              </Typography.Title>
              <Typography.Paragraph className="course-lesson-body">
                {tCourse(step.body, locale)}
              </Typography.Paragraph>
              {step.hint && (
                <Typography.Paragraph type="secondary" className="course-lesson-hint">
                  {tCourse(step.hint, locale)}
                </Typography.Paragraph>
              )}
              {installError && <Alert type="error" showIcon title={installError} />}
              <Space wrap className="course-lesson-actions">
                {step.action && step.action.type !== "none" && (
                  <Button
                    loading={installMutation.isPending}
                    onClick={() => runAction(step.action)}
                    data-testid="course-step-action"
                  >
                    {step.actionLabel
                      ? tCourse(step.actionLabel, locale)
                      : locale === "ru"
                        ? "Сделать"
                        : "Do it"}
                  </Button>
                )}
                {(() => {
                  const relatedDocs = currentModule.docs ?? [];
                  const openDocSlug = step.docSlug || relatedDocs[0];
                  return openDocSlug ? (
                    <Button
                      onClick={() => openDoc(openDocSlug)}
                      data-testid="course-open-doc"
                    >
                      {step.docLabel
                        ? tCourse(step.docLabel, locale)
                        : titles.readDoc}
                    </Button>
                  ) : null;
                })()}
                {!isLastStep && (
                  <Button
                    type="primary"
                    onClick={() => onSetStepIndex(stepIndex + 1)}
                    data-testid="course-next"
                  >
                    {titles.next}
                  </Button>
                )}
                {isLastStep && (
                  <Button
                    type="primary"
                    onClick={onCompleteModule}
                    data-testid="course-complete-module"
                  >
                    {titles.finishModule}
                  </Button>
                )}
              </Space>
              {(currentModule.docs?.length ?? 0) > 0 && (
                <div className="course-related-docs">
                  <Typography.Text type="secondary">{titles.related}: </Typography.Text>
                  <Space size={[4, 4]} wrap>
                    {(currentModule.docs ?? []).map((slug) => (
                      <Button key={slug} size="small" type="link" onClick={() => openDoc(slug)}>
                        {slug}
                      </Button>
                    ))}
                  </Space>
                </div>
              )}
            </div>
          )}
        </div>
      </aside>
    </ModalPortal>
  );
}
