import { useEffect, useMemo, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Typography } from "antd";
import { useTranslation } from "react-i18next";
import { fetchPlatformDoc } from "../../api/platformDocs";
import { CourseDocMarkdown } from "../../course/CourseDocMarkdown";
import {
  DOCS_LIBRARY,
  DOCS_LIBRARY_HOME_SLUG,
  entryTitle,
  sectionTitle,
  type DocsLibrarySectionId,
} from "../../course/docsLibrary";
import { extractDocToc } from "../../course/docToc";
import {
  DOC_VIEWER_OPEN_EVENT,
  requestDocOpen,
  type DocViewerOpenDetail,
} from "../../course/docViewerStorage";
import { resolveCourseLocale } from "../../course/localize";
import ModalPortal from "../../ui/ModalPortal";
import {
  defaultDocViewerPos,
  DOC_VIEWER_POS_KEY,
  useDraggableFab,
} from "../../ui/useDraggableFab";

export type PlatformDocViewerProps = {
  active: boolean;
  expanded: boolean;
  slug: string | null;
  onExpand: () => void;
  onMinimize: () => void;
  onClose: () => void;
};

export default function PlatformDocViewer({
  active,
  expanded,
  slug,
  onExpand,
  onMinimize,
  onClose,
}: PlatformDocViewerProps) {
  const { i18n } = useTranslation();
  const locale = resolveCourseLocale(i18n.language);
  const articleRef = useRef<HTMLElement | null>(null);
  const [openSections, setOpenSections] = useState<Set<DocsLibrarySectionId>>(
    () => new Set(["overview"]),
  );
  const [showLibrary, setShowLibrary] = useState(true);

  const drag = useDraggableFab(expanded, {
    storageKey: DOC_VIEWER_POS_KEY,
    defaultPos: defaultDocViewerPos,
    size: 56,
    maxDrawerWidth: 860,
  });

  useEffect(() => {
    const onOpen = (event: Event) => {
      const detail = (event as CustomEvent<DocViewerOpenDetail>).detail;
      if (detail?.library) {
        setShowLibrary(true);
      }
      if (detail?.sectionId) {
        setOpenSections((prev) => new Set(prev).add(detail.sectionId as DocsLibrarySectionId));
      }
    };
    window.addEventListener(DOC_VIEWER_OPEN_EVENT, onOpen);
    return () => window.removeEventListener(DOC_VIEWER_OPEN_EVENT, onOpen);
  }, []);

  useEffect(() => {
    if (!slug) {
      return;
    }
    const owner = DOCS_LIBRARY.find((section) =>
      section.entries.some((entry) => entry.slug === slug),
    );
    if (owner) {
      setOpenSections((prev) => new Set(prev).add(owner.id));
    }
  }, [slug]);

  const docQuery = useQuery({
    queryKey: ["platform-doc", locale, slug],
    queryFn: () => {
      if (!slug) {
        return Promise.reject(new Error("missing document slug"));
      }
      return fetchPlatformDoc(locale, slug);
    },
    enabled: Boolean(active && slug),
    retry: 1,
  });

  const toc = useMemo(
    () => (docQuery.data?.markdown ? extractDocToc(docQuery.data.markdown) : []),
    [docQuery.data?.markdown],
  );

  const titles = useMemo(
    () => ({
      chip: locale === "ru" ? "Документация" : "Docs",
      minimize: locale === "ru" ? "Свернуть" : "Minimize",
      restore: locale === "ru" ? "Открыть документацию" : "Open docs",
      close: locale === "ru" ? "Закрыть" : "Close",
      toc: locale === "ru" ? "В этой статье" : "In this article",
      library: locale === "ru" ? "Разделы" : "Sections",
      libraryToggle: locale === "ru" ? "Все разделы" : "All sections",
      home: locale === "ru" ? "К обзору" : "Overview",
      drag:
        locale === "ru"
          ? "Потяните кнопку «Документация», чтобы сдвинуть окно"
          : "Drag the Docs button to move this panel",
      missing:
        locale === "ru"
          ? "Текст не найден на этом стенде. Запускайте сервер из корня репозитория или задайте ISPF_DOCS_ROOT."
          : "Article not found on this install. Run the server from the repo root or set ISPF_DOCS_ROOT.",
    }),
    [locale],
  );

  const scrollToHeading = (id: string) => {
    const root = articleRef.current;
    if (!root) {
      return;
    }
    const el = root.querySelector(`[id="${id.replace(/"/g, "")}"]`);
    if (el instanceof HTMLElement) {
      el.scrollIntoView({ behavior: "smooth", block: "start" });
    }
  };

  const toggleSection = (id: DocsLibrarySectionId) => {
    setOpenSections((prev) => {
      const next = new Set(prev);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  };

  if (!active || !slug) {
    return null;
  }

  const chipLabel = expanded ? titles.minimize : titles.restore;
  const chip = (
    <button
      type="button"
      className={`first-run-tutor-chip platform-doc-chip${expanded ? " open" : ""}${drag.dragging ? " dragging" : ""}`}
      style={drag.buttonStyle}
      data-testid="platform-doc-chip"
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
      <span className="first-run-tutor-chip-label">{titles.chip}</span>
      <span className="first-run-tutor-chip-step">{slug}</span>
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
        className="first-run-tutor platform-doc-viewer"
        style={drag.drawerStyle}
        data-testid="platform-doc-viewer"
        aria-label={titles.chip}
      >
        <header className="first-run-tutor-head">
          <div>
            <strong>{docQuery.data?.title || slug}</strong>
            <div className="first-run-tutor-sub">
              {titles.chip} · {slug}
            </div>
          </div>
          <div className="first-run-tutor-head-actions">
            <Button
              type="text"
              size="small"
              onClick={() => {
                setShowLibrary(true);
                requestDocOpen(DOCS_LIBRARY_HOME_SLUG, { library: true });
              }}
              data-testid="platform-doc-library"
            >
              {titles.libraryToggle}
            </Button>
            <Button type="text" size="small" onClick={onMinimize} data-testid="platform-doc-minimize">
              {titles.minimize}
            </Button>
            <Button type="text" size="small" onClick={onClose} data-testid="platform-doc-close">
              {titles.close}
            </Button>
          </div>
        </header>

        <div className="platform-doc-viewer-body">
          <nav className="platform-doc-toc" aria-label={titles.library} data-testid="platform-doc-library-nav">
            <div className="platform-doc-toc-title">{titles.library}</div>
            {showLibrary && (
              <div className="platform-doc-library">
                {DOCS_LIBRARY.map((section) => {
                  const open = openSections.has(section.id);
                  return (
                    <div key={section.id} className="platform-doc-library-section">
                      <button
                        type="button"
                        className="platform-doc-library-section-btn"
                        aria-expanded={open}
                        onClick={() => toggleSection(section.id)}
                      >
                        <span aria-hidden>{open ? "▾" : "▸"}</span>
                        {sectionTitle(section, locale)}
                      </button>
                      {open && (
                        <ul className="platform-doc-library-list">
                          {section.entries.map((entry) => (
                            <li key={entry.slug}>
                              <button
                                type="button"
                                className={`platform-doc-toc-link${slug === entry.slug ? " active" : ""}`}
                                onClick={() => requestDocOpen(entry.slug)}
                                data-testid={`platform-doc-lib-${entry.slug}`}
                              >
                                {entryTitle(entry, locale)}
                              </button>
                            </li>
                          ))}
                        </ul>
                      )}
                    </div>
                  );
                })}
              </div>
            )}

            {toc.length > 0 && (
              <div className="platform-doc-article-toc">
                <div className="platform-doc-toc-title">{titles.toc}</div>
                <ol className="platform-doc-toc-list">
                  {toc.map((item) => (
                    <li key={item.id} data-level={item.level}>
                      <button
                        type="button"
                        className="platform-doc-toc-link"
                        onClick={() => scrollToHeading(item.id)}
                      >
                        {item.text}
                      </button>
                    </li>
                  ))}
                </ol>
              </div>
            )}
          </nav>

          <article ref={articleRef} className="platform-doc-article">
            {docQuery.isLoading && (
              <Typography.Paragraph type="secondary">…</Typography.Paragraph>
            )}
            {docQuery.isError && <Alert type="warning" showIcon title={titles.missing} />}
            {docQuery.data && (
              <CourseDocMarkdown
                markdown={docQuery.data.markdown}
                onOpenDoc={(next) => requestDocOpen(next)}
              />
            )}
          </article>
        </div>
      </aside>
    </ModalPortal>
  );
}
