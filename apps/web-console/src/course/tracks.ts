import type { CourseLocale, CourseTrack, LocalizedText } from "./types";

export const COURSE_TRACK_ORDER: CourseTrack[] = [
  "start",
  "model",
  "compute",
  "screens",
  "marketplace",
  "ops",
  "ship",
];

export const COURSE_TRACK_LABELS: Record<CourseTrack, LocalizedText> = {
  start: { en: "Start here", ru: "С чего начать" },
  model: { en: "Tree and equipment", ru: "Дерево и оборудование" },
  compute: { en: "Logic and history", ru: "Логика и история" },
  screens: { en: "Screens and shift", ru: "Экраны и смена" },
  marketplace: { en: "Marketplace projects", ru: "Проекты из каталога" },
  ops: { en: "Operations", ru: "Эксплуатация" },
  ship: { en: "Ship and hygiene", ru: "Поставка и аккуратность" },
};

export function trackLabel(track: CourseTrack, locale: CourseLocale): string {
  return COURSE_TRACK_LABELS[track][locale];
}
