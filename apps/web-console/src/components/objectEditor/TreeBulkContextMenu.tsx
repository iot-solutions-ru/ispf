import { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { pollDriver } from "../../api/drivers";
import {
  canCreateChildAt,
  canCreateVisualGroupAt,
  createContextMenuLabel,
  resolveVisualGroupParentPath,
} from "../../utils/object/createObjectMode";
import { useTreeBulkActions, type TreeBulkActionsConfig } from "../../hooks/useTreeBulkActions";

export interface TreeContextMenuState {
  x: number;
  y: number;
  contextPath: string | null;
  contextObjectType?: TreeBulkActionsConfig["contextObjectType"];
}

interface TreeBulkContextMenuProps extends TreeBulkActionsConfig {
  menu: TreeContextMenuState | null;
  onClose: () => void;
  onDriverWrite?: (devicePath: string) => void;
}

export default function TreeBulkContextMenu({
  menu,
  onClose,
  onDriverWrite,
  ...config
}: TreeBulkContextMenuProps) {
  const { t } = useTranslation("explorer");
  const queryClient = useQueryClient();
  const menuRef = useRef<HTMLDivElement>(null);
  const [selectedGroupPath, setSelectedGroupPath] = useState("");
  const actions = useTreeBulkActions({ ...config, contextPath: menu?.contextPath, contextObjectType: menu?.contextObjectType });

  const pollMutation = useMutation({
    mutationFn: (devicePath: string) => pollDriver(devicePath),
    onSuccess: (_status, devicePath) => {
      queryClient.invalidateQueries({ queryKey: ["driver-status", devicePath] });
      queryClient.invalidateQueries({ queryKey: ["variables", devicePath] });
      queryClient.invalidateQueries({ queryKey: ["objects"] });
    },
  });

  useEffect(() => {
    setSelectedGroupPath("");
  }, [menu?.x, menu?.y, menu?.contextPath]);

  useEffect(() => {
    if (!menu) {
      return;
    }
    const opener = document.activeElement;
    const items = () => Array.from(menuRef.current?.querySelectorAll<HTMLButtonElement>('button[role="menuitem"]:enabled') ?? []);
    items()[0]?.focus({ preventScroll: true });
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.target instanceof HTMLButtonElement && menuRef.current?.contains(event.target)) {
        const choices = items();
        const current = choices.indexOf(event.target);
        if (choices.length && ["ArrowUp", "ArrowDown", "Home", "End"].includes(event.key)) {
          event.preventDefault();
          const step = event.key === "ArrowUp" ? -1 : 1;
          const index = event.key === "Home" ? 0 : event.key === "End" ? choices.length - 1
            : (current + step + choices.length) % choices.length;
          choices[index]?.focus();
        }
      }
      if (event.key === "Escape") {
        if (opener instanceof HTMLElement) opener.focus({ preventScroll: true });
        onClose();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [menu, onClose]);

  useEffect(() => {
    if (!menu || !menuRef.current) {
      return;
    }
    const rect = menuRef.current.getBoundingClientRect();
    const padding = 8;
    let x = menu.x;
    let y = menu.y;
    if (rect.right > window.innerWidth - padding) {
      x = Math.max(padding, window.innerWidth - rect.width - padding);
    }
    if (rect.bottom > window.innerHeight - padding) {
      y = Math.max(padding, window.innerHeight - rect.height - padding);
    }
    if (x !== menu.x || y !== menu.y) {
      menuRef.current.style.left = `${x}px`;
      menuRef.current.style.top = `${y}px`;
    }
  }, [menu, actions.visualGroups.length]);

  if (!menu) {
    return null;
  }

  const contextPath = menu.contextPath;
  const { onCreateChild, onCreateVisualGroup } = config;
  const canCreateChild = Boolean(
    contextPath
    && onCreateChild
    && canCreateChildAt(contextPath, menu.contextObjectType),
  );
  const visualGroupParentPath = contextPath
    ? resolveVisualGroupParentPath(contextPath, menu.contextObjectType)
    : null;
  const canCreateVisualGroup = Boolean(
    contextPath
    && visualGroupParentPath
    && onCreateVisualGroup
    && canCreateVisualGroupAt(contextPath, menu.contextObjectType),
  );
  const createLabel = menu.contextPath ? createContextMenuLabel(menu.contextPath) : "";
  const isDeviceContext = menu.contextObjectType === "DEVICE" && Boolean(menu.contextPath);

  const addToGroupDisabledReason = !actions.canAddToGroup
    ? actions.hasMixedCatalogSelection
      ? t("bulk.mixedCatalogSelection")
      : t("bulk.noSelection")
    : actions.visualGroups.length === 0
      ? t("bulk.noVisualGroupsInCatalog")
      : "";

  const item = (
    label: string,
    onClick: () => void,
    options?: { disabled?: boolean; danger?: boolean },
  ) => (
    <button
      type="button"
      role="menuitem"
      className={`tree-context-menu-item${options?.danger ? " danger" : ""}`}
      disabled={options?.disabled}
      onClick={() => {
        onClick();
        onClose();
      }}
    >
      {label}
    </button>
  );

  const handleAddToGroup = () => {
    if (!selectedGroupPath || actions.isAddingToGroup) {
      return;
    }
    actions.addToGroup(selectedGroupPath);
    onClose();
  };

  return (
    <>
      <div
        className="tree-context-menu-backdrop"
        onPointerDown={(event) => {
          event.preventDefault();
          event.stopPropagation();
          onClose();
        }}
        onClick={(event) => {
          event.preventDefault();
          event.stopPropagation();
        }}
        onContextMenu={(event) => {
          event.preventDefault();
          event.stopPropagation();
          onClose();
        }}
      />
      <div
        ref={menuRef}
        className="tree-context-menu"
        style={{ left: menu.x, top: menu.y }}
        onContextMenu={(event) => event.preventDefault()}
      >
        <div role="menu">
          {canCreateChild && onCreateChild && contextPath && item(
            createLabel,
            () => onCreateChild(contextPath),
          )}
          {canCreateVisualGroup && onCreateVisualGroup && visualGroupParentPath && item(
            t("contextMenu.create.visual-group"),
            () => onCreateVisualGroup(visualGroupParentPath),
          )}
          {isDeviceContext && contextPath && (
            <>
              <div className="tree-context-menu-sep" role="separator" />
              {item(
                t("contextMenu.driver.poll"),
                () => pollMutation.mutate(contextPath),
                { disabled: pollMutation.isPending },
              )}
              {onDriverWrite && item(
                t("contextMenu.driver.write"),
                () => onDriverWrite(contextPath),
              )}
            </>
          )}
          {(canCreateChild || canCreateVisualGroup) && (
            <div className="tree-context-menu-sep" role="separator" />
          )}
          {item(t("bulk.selectAll"), actions.selectAll)}
          {item(t("bulk.clearSelection"), actions.clearSelection, { disabled: !actions.hasSelection })}
          <div className="tree-context-menu-sep" role="separator" />
          {item(t("bulk.deleteObjects"), actions.deleteSelected, {
            disabled:
              !actions.hasSelection
              || actions.isDeleting
              || actions.deletablePaths.length === 0
              || actions.hasNonDeletableSelection,
            danger: true,
          })}
          {item(t("bulk.removeFromGroup"), actions.removeFromGroup, {
            disabled: !actions.hasGroupRefs || actions.isRemovingFromGroup,
          })}
          <div className="tree-context-menu-sep" role="separator" />
        </div>
        <div className="tree-context-menu-field">
          <span className="tree-context-menu-label">{t("bulk.addToGroup")}</span>
          <select
            aria-label={t("bulk.addToGroup")}
            className="tree-context-menu-select"
            value={selectedGroupPath}
            disabled={
              !actions.canAddToGroup
              || actions.visualGroups.length === 0
              || actions.isAddingToGroup
            }
            onChange={(event) => setSelectedGroupPath(event.target.value)}
          >
            <option value="">
              {addToGroupDisabledReason || t("bulk.chooseGroup")}
            </option>
            {actions.visualGroups.map((group) => (
              <option key={group.path} value={group.path}>
                {group.displayName}
              </option>
            ))}
          </select>
          <button
            type="button"
            className="tree-context-menu-item tree-context-menu-apply"
            disabled={
              !selectedGroupPath
              || actions.isAddingToGroup
              || !actions.canAddToGroup
            }
            onClick={handleAddToGroup}
          >
            {actions.isAddingToGroup ? t("bulk.addingToGroup") : t("bulk.addToGroupApply")}
          </button>
        </div>
      </div>
    </>
  );
}
