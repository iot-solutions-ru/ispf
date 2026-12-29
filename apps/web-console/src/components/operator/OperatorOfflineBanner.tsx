import { useCallback, useMemo, useSyncExternalStore } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { variableFallback } from "../../utils/operator/variableFallback";
import { Alert } from "antd";
import { useTranslation } from "react-i18next";
import { formatUserDateTime } from "../../utils/ui/formatDateTime";

interface OperatorOfflineBannerProps {
  visible: boolean;
  cachedAt?: string | null;
  reconnecting?: boolean;
}

export default function OperatorOfflineBanner({
  visible,
  cachedAt,
  reconnecting,
}: OperatorOfflineBannerProps) {
  const { t } = useTranslation("operator");

  const cache = useQueryClient().getQueryCache();
  const subscribe = useCallback((notify: () => void) => cache.subscribe(({ query }) => {
    if (query.queryKey[0] === "variables" || query.queryKey[0] === "variables-batch") notify();
  }), [cache]);
  const readWarning = useMemo(() => {
    const saved = new WeakMap<object, ReturnType<typeof variableFallback>>();
    return () => {
      let oldest: string | null = null;
      const missing = new Set<string>();
      for (const query of cache.getAll()) {
        const [kind, key] = query.queryKey;
        if (kind !== "variables" && kind !== "variables-batch") continue;
        if (!query.isActive() || (query.state.fetchStatus !== "paused" && !query.state.error)) continue;
        const paths = Array.isArray(key) ? key : [String(key)];
        let fallback = saved.get(query.state);
        if (!fallback) {
          fallback = variableFallback(paths, query.state.error);
          saved.set(query.state, fallback);
        }
        const { cachedAt, missingPaths } = fallback;
        if (cachedAt && (!oldest || cachedAt < oldest)) oldest = cachedAt;
        for (const path of missingPaths) missing.add(path);
      }
      return [
        oldest && t("offline.readings", { time: formatUserDateTime(oldest) }),
        missing.size > 0 && t("offline.missing", { paths: [...missing].slice(0, 5).join(", ") + (missing.size > 5 ? " " + t("offline.morePaths", { total: missing.size - 5 }) : "") }),
      ].filter(Boolean).join(" ");
    };
  }, [cache, t]);
  const warning = useSyncExternalStore(subscribe, readWarning);

  if (!visible && !reconnecting && !warning) return null;

  const message = warning || (reconnecting
        ? t("offline.reconnecting")
        : t("offline.staleBanner", {
            time: cachedAt ? formatUserDateTime(cachedAt) : t("offline.unknownTime"),
          }));

  return (
    <Alert
      className="operator-offline-banner"
      data-testid="operator-offline-banner"
      role="status"
      type={warning ? "warning" : "info"}
      title={message}
    />
  );
}
