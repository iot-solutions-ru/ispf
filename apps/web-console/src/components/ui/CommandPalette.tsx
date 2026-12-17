import { useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import ModalPortal from "../../ui/ModalPortal";
import type { ObjectSummary } from "../../types";
import { useObjectTreeSearch } from "../../hooks/useObjectTreeSearch";
import { OBJECT_SEARCH_MIN_CHARS } from "../../utils/tree/treeSearch";

export type CommandPaletteWorkspace = "explorer" | "system" | "ai-studio";

interface CommandPaletteProps {
  open: boolean;
  onClose: () => void;
  objects: ObjectSummary[];
  canConfigure: boolean;
  isAdmin: boolean;
  onSelectPath: (path: string) => void;
  onOpenWorkspace: (tab: CommandPaletteWorkspace) => void;
  onOpenDocs?: () => void;
  onCreate?: () => void;
}

type PaletteItem = {
  id: string;
  label: string;
  hint?: string;
  group: "actions" | "objects";
  run: () => void;
};

export default function CommandPalette({
  open,
  onClose,
  objects,
  canConfigure,
  isAdmin,
  onSelectPath,
  onOpenWorkspace,
  onOpenDocs,
  onCreate,
}: CommandPaletteProps) {
  const { t } = useTranslation(["shell", "common", "explorer"]);
  const [query, setQuery] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const executed = useRef(false);
  const inputRef = useRef<HTMLInputElement>(null);
  const objectSearch = useObjectTreeSearch(query, open, { limit: 24 });

  useEffect(() => {
    if (!open) {
      return;
    }
    setQuery("");
    setActiveIndex(0);
    executed.current = false;
    const opener = document.activeElement;
    const id = window.requestAnimationFrame(() => inputRef.current?.focus());
    return () => {
      window.cancelAnimationFrame(id);
      if (executed.current) return;
      if (opener instanceof HTMLElement && opener !== document.body && opener.isConnected) {
        opener.focus();
      } else {
        document.getElementById("admin-search-trigger")?.focus();
      }
    };
  }, [open]);

  const items = useMemo(() => {
    const q = query.trim().toLowerCase();
    const actions: PaletteItem[] = [
      {
        id: "ws-explorer",
        label: t("shell:admin.tab.explorer"),
        hint: t("shell:commandPalette.hintExplorer"),
        group: "actions",
        run: () => onOpenWorkspace("explorer"),
      },
    ];
    if (onOpenDocs) {
      actions.push({
        id: "open-docs",
        label: t("shell:commandPalette.openDocs"),
        hint: t("shell:commandPalette.hintDocs"),
        group: "actions",
        run: () => onOpenDocs(),
      });
    }
    if (isAdmin) {
      actions.push({
        id: "ws-system",
        label: t("shell:admin.tab.system"),
        hint: t("shell:commandPalette.hintSystem"),
        group: "actions",
        run: () => onOpenWorkspace("system"),
      });
    }
    if (canConfigure) {
      actions.push({
        id: "ws-ai",
        label: t("shell:admin.tab.aiStudio"),
        hint: t("shell:commandPalette.hintAi"),
        group: "actions",
        run: () => onOpenWorkspace("ai-studio"),
      });
      if (onCreate) {
        actions.push({
          id: "create",
          label: t("shell:commandPalette.createObject"),
          hint: t("shell:commandPalette.hintCreate"),
          group: "actions",
          run: () => onCreate(),
        });
      }
    }

    const filteredActions = q
      ? actions.filter(
          (item) =>
            item.label.toLowerCase().includes(q)
            || (item.hint ?? "").toLowerCase().includes(q),
        )
      : actions;

    const searchableObjects: ObjectSummary[] =
      query.trim().length >= OBJECT_SEARCH_MIN_CHARS && objectSearch.data?.objects
        ? objectSearch.data.objects
        : objects;

    const objectMatches = searchableObjects
      .filter((obj) => {
        if (!q) {
          return obj.type === "DASHBOARD" || obj.path.split(".").length <= 4;
        }
        return (
          obj.path.toLowerCase().includes(q)
          || obj.displayName.toLowerCase().includes(q)
          || obj.type.toLowerCase().includes(q)
        );
      })
      .slice(0, 24)
      .map((obj) => ({
        id: `obj-${obj.path}`,
        label: obj.displayName || obj.path,
        hint: `${obj.type} · ${obj.path}`,
        group: "objects" as const,
        run: () => onSelectPath(obj.path),
      }));

    return [...filteredActions, ...objectMatches];
  }, [
    canConfigure,
    isAdmin,
    objectSearch.data,
    objects,
    onCreate,
    onOpenDocs,
    onOpenWorkspace,
    onSelectPath,
    query,
    t,
  ]);

  useEffect(() => {
    setActiveIndex(0);
  }, [query]);

  useEffect(() => {
    if (!open) {
      return;
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Tab") {
        event.preventDefault();
        inputRef.current?.focus();
        return;
      }
      if (event.key === "Escape") {
        event.preventDefault();
        onClose();
        return;
      }
      if (event.key === "ArrowDown") {
        event.preventDefault();
        setActiveIndex((i) => Math.min(i + 1, Math.max(0, items.length - 1)));
        return;
      }
      if (event.key === "ArrowUp") {
        event.preventDefault();
        setActiveIndex((i) => Math.max(i - 1, 0));
        return;
      }
      if (event.key === "Enter" && items[activeIndex]) {
        event.preventDefault();
        executed.current = true;
        items[activeIndex].run();
        onClose();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [activeIndex, items, onClose, open]);

  useEffect(() => {
    if (open) document.getElementById("command-result-" + activeIndex)?.scrollIntoView?.({ block: "nearest" });
  }, [open, activeIndex, query]);

  if (!open) {
    return null;
  }

  return (
    <ModalPortal>
      <div className="command-palette-backdrop" role="presentation" onClick={onClose}>
        <div
          className="command-palette"
          role="dialog"
          aria-modal="true"
          aria-label={t("shell:commandPalette.title")}
          onClick={(e) => e.stopPropagation()}
        >
          <input
            ref={inputRef}
            type="search"
            role="combobox"
            aria-expanded={items.length > 0}
            aria-autocomplete="list"
            aria-controls="command-results"
            aria-activedescendant={items[activeIndex] ? "command-result-" + activeIndex : undefined}
            className="command-palette-input"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t("shell:commandPalette.placeholder")}
            aria-label={t("shell:commandPalette.placeholder")}
          />
          <ul id="command-results" className="command-palette-list" role="listbox" aria-label={t("shell:commandPalette.title")}>
            {items.length === 0 && (
              <li role="option" aria-selected={false} aria-disabled="true" className="command-palette-empty op-muted">{t("common:empty.noMatches")}</li>
            )}
            {items.map((item, index) => (
              <li key={item.id} role="presentation">
                <button
                  type="button"
                  role="option"
                  id={"command-result-" + index}
                  tabIndex={-1}
                  aria-selected={index === activeIndex}
                  className={`command-palette-item${index === activeIndex ? " active" : ""}`}
                  onMouseEnter={() => setActiveIndex(index)}
                  onClick={() => {
                    executed.current = true;
                    item.run();
                    onClose();
                  }}
                >
                  <span className="command-palette-item-label">{item.label}</span>
                  {item.hint && <span className="command-palette-item-hint">{item.hint}</span>}
                </button>
              </li>
            ))}
          </ul>
          <footer className="command-palette-footer op-muted">
            {t("shell:commandPalette.footer")}
          </footer>
        </div>
      </div>
    </ModalPortal>
  );
}
