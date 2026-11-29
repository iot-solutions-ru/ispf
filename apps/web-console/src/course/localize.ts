import type { CourseLocale, LocalizedText } from "./types";

export function resolveCourseLocale(language: string | undefined): CourseLocale {
  return language?.toLowerCase().startsWith("ru") ? "ru" : "en";
}

export function tCourse(text: LocalizedText, locale: CourseLocale): string {
  return text[locale] || text.en;
}
