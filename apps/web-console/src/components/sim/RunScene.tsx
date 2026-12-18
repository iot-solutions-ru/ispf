import { useEffect, useMemo, useRef, useState } from "react";
import type { PoseEntity, PoseFrame } from "./posePlayback";

import { sceneBounds, validPoint } from "./sceneData";

function draw(canvas: HTMLCanvasElement | null, entities: PoseEntity[],
              bounds: ReturnType<typeof sceneBounds>, angle?: number) {
  const ctx = canvas?.getContext("2d");
  if (!ctx || !canvas) return;
  const { width, height } = canvas;
  ctx.clearRect(0, 0, width, height);
  const c = Math.cos(angle ?? 0), s = Math.sin(angle ?? 0);
  const project = (x: number, y: number) => {
    const depth = x * s + y * c;
    const zoom = angle == null ? 1 : 3 / (3 - depth * 0.8);
    return { x: width / 2 + (x * c - y * s) * 102 * zoom,
      y: height / 2 + depth * (angle == null ? 102 : 60) * zoom, zoom };
  };
  ctx.strokeStyle = "#294158";
  ctx.beginPath();
  for (let i = -4; i <= 4; i++) {
    for (const swap of [true, false]) {
      const start = swap ? project(-1, i / 4) : project(i / 4, -1);
      const end = swap ? project(1, i / 4) : project(i / 4, 1);
      ctx.moveTo(start.x, start.y);
      ctx.lineTo(end.x, end.y);
    }
  }
  ctx.stroke();
  const points = entities.map(e => ({
    ...project((e.x - bounds.x) / bounds.radius, (e.y - bounds.y) / bounds.radius), e,
  })).sort((a, b) => a.y - b.y);
  for (const { x, y, zoom, e } of points) {
    const r = 6 * zoom;
    const color = isWagon(e) ? "#ffc267" : "#51ddcc";
    const light = ctx.createRadialGradient(x - r / 3, y - r / 3, 0, x, y, r);
    light.addColorStop(0, "#ffffff");
    light.addColorStop(0.45, color);
    light.addColorStop(1, "#294158");
    ctx.fillStyle = angle == null ? color : light;
    ctx.beginPath();
    if (angle == null && isWagon(e)) ctx.rect(x - 8, y - 4, 16, 8);
    else ctx.arc(x, y, r, 0, Math.PI * 2);
    ctx.fill();
    if (points.length <= 25) {
      ctx.fillStyle = "#e5f4ff";
      ctx.fillText(String(e.id), x + r + 2, y + 3);
    }
  }
}

function isWagon(e: PoseEntity) {
  return /wagon/i.test(e.type ?? "");
}

export function RunScene({ frames, index, wagonsOnly, title }: {
  frames: PoseFrame[]; index: number; wagonsOnly: boolean; title: string;
}) {
  const plan = useRef<HTMLCanvasElement>(null);
  const perspective = useRef<HTMLCanvasElement>(null);
  const [rotation, setRotation] = useState(30);
  const bounds = useMemo(() => sceneBounds(frames), [frames]);
  useEffect(() => {
    const points = frames[Math.min(index, frames.length - 1)]?.entities
      .filter(e => validPoint(e) && (!wagonsOnly || isWagon(e))) ?? [];
    draw(plan.current, points, bounds);
    draw(perspective.current, points, bounds, rotation * Math.PI / 180);
  }, [bounds, frames, index, rotation, wagonsOnly]);
  const style = { background: "#0f172a", maxWidth: "100%", height: "auto", display: "block" };
  return <div style={{ display: "flex", flexWrap: "wrap", alignItems: "start", gap: 12, marginTop: 8 }}>
    <canvas ref={plan} width={420} height={240} style={style} aria-label="2D" />
    <div style={{ maxWidth: "100%" }}>
      <canvas ref={perspective} width={320} height={240} style={style} aria-label={title} />
      <label>{title} · {rotation}°
        <input type="range" min={-180} max={180} value={rotation}
          onChange={event => setRotation(event.target.valueAsNumber)} />
      </label>
    </div>
  </div>;
}
