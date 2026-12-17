import { Alert, Button, Space, Typography } from "antd";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { fetchDriverStatus } from "../../api/drivers";
import { driverConnectionState } from "../../utils/driverDefaults";

export default function DeviceSetupResult({ path, onOpen }: { path: string; onOpen: () => void }) {
  const { t } = useTranslation(["explorer", "common"]);
  const status = useQuery({
    queryKey: ["driver-status", path],
    queryFn: () => fetchDriverStatus(path),
    retry: false,
    staleTime: 0,
    refetchOnMount: "always",
  });
  const result = status.isError || !status.data ? "unknown" : driverConnectionState(status.data);
  return (
    <Space orientation="vertical" className="device-result">
      <Typography.Text code>{path}</Typography.Text>
      <Alert showIcon type="success" title={t("setup.created")} />
      <div role="status">
        <Alert showIcon type={status.isFetching ? "info" : result === "connected" ? "success" : "warning"}
          title={status.isFetching ? t("setup.checking") : t(`setup.${result}`)} />
      </div>
      <Space wrap>
        <Button loading={status.isFetching} onClick={() => status.refetch()}>{t("setup.recheck")}</Button>
        <Button type="primary" onClick={onOpen}>{t("common:action.open")}</Button>
      </Space>
    </Space>
  );
}
