import type { CourseLocale, CourseModule, CourseTrack, LocalizedText } from "./types";

export type DocsLibrarySectionId =
  | "overview"
  | "model"
  | "compute"
  | "screens"
  | "marketplace"
  | "ops"
  | "ship"
  | "reference";

export type DocsLibraryEntry = {
  slug: string;
  title: LocalizedText;
};

export type DocsLibrarySection = {
  id: DocsLibrarySectionId;
  title: LocalizedText;
  entries: DocsLibraryEntry[];
};

/** Curated platform docs index for the floating reader (allowlisted slugs only). */
export const DOCS_LIBRARY: DocsLibrarySection[] = [
  {
    id: "overview",
    title: { en: "Overview", ru: "Обзор" },
    entries: [
      { slug: "learn", title: { en: "Learning guide", ru: "Учебное руководство" } },
      { slug: "getting-started", title: { en: "Getting started", ru: "Быстрый старт" } },
      { slug: "product", title: { en: "Product", ru: "Продукт" } },
      { slug: "architecture", title: { en: "Architecture", ru: "Архитектура" } },
      { slug: "glossary", title: { en: "Glossary", ru: "Глоссарий" } },
    ],
  },
  {
    id: "model",
    title: { en: "Tree and equipment", ru: "Дерево и оборудование" },
    entries: [
      { slug: "object-model", title: { en: "Object model", ru: "Модель объектов" } },
      { slug: "drivers", title: { en: "Drivers", ru: "Драйверы" } },
      { slug: "blueprints", title: { en: "Blueprints", ru: "Шаблоны" } },
      { slug: "application-principles", title: { en: "Application principles", ru: "Принципы приложений" } },
      { slug: "platform-logic", title: { en: "Platform logic", ru: "Логика платформы" } },
      { slug: "virt-cluster", title: { en: "Sample cluster", ru: "Учебный кластер" } },
    ],
  },
  {
    id: "compute",
    title: { en: "Logic and history", ru: "Логика и история" },
    entries: [
      { slug: "bindings", title: { en: "Bindings", ru: "Правила расчёта" } },
      { slug: "expression-language", title: { en: "Expression language", ru: "Язык выражений" } },
      { slug: "object-functions", title: { en: "Object functions", ru: "Функции объекта" } },
      { slug: "variable-history", title: { en: "Variable history", ru: "История переменных" } },
      { slug: "historian-tiers", title: { en: "Historian tiers", ru: "Где хранится история" } },
      { slug: "automation", title: { en: "Automation", ru: "Автоматизация" } },
      { slug: "workflows", title: { en: "Workflows", ru: "Процессы" } },
      { slug: "messaging", title: { en: "Messaging / MQTT", ru: "Сообщения и MQTT" } },
    ],
  },
  {
    id: "screens",
    title: { en: "Screens and shift", ru: "Экраны и смена" },
    entries: [
      { slug: "dashboards", title: { en: "Dashboards", ru: "Экраны" } },
      { slug: "widgets", title: { en: "Widgets", ru: "Виджеты" } },
      { slug: "scada", title: { en: "SCADA", ru: "Мнемосхемы" } },
      { slug: "reports", title: { en: "Reports", ru: "Отчёты" } },
      { slug: "operator-guide", title: { en: "Operator guide", ru: "Руководство оператора" } },
      { slug: "operator-apps", title: { en: "Operator apps", ru: "Приложения оператора" } },
      { slug: "web-console", title: { en: "Web console", ru: "Веб-консоль" } },
      { slug: "ai-development", title: { en: "AI Studio", ru: "ИИ-студия" } },
    ],
  },
  {
    id: "marketplace",
    title: { en: "Catalog and demos", ru: "Каталог и демо" },
    entries: [
      { slug: "marketplace", title: { en: "Marketplace", ru: "Каталог решений" } },
      { slug: "applications", title: { en: "Applications", ru: "Приложения" } },
      { slug: "lab-training", title: { en: "Lab Training", ru: "Lab Training" } },
      { slug: "lab-without-plc", title: { en: "Lab without a PLC", ru: "Лаба без ПЛК" } },
      {
        slug: "reference-building-hvac-walkthrough",
        title: { en: "Building HVAC", ru: "Building HVAC" },
      },
      { slug: "reference-mes-walkthrough", title: { en: "MES Reference", ru: "MES Reference" } },
      {
        slug: "reference-mini-tec-walkthrough",
        title: { en: "Mini TEC", ru: "Mini TEC" },
      },
      { slug: "customer-demo-playbook", title: { en: "Demo playbook", ru: "Сценарий демо" } },
    ],
  },
  {
    id: "ops",
    title: { en: "Operations", ru: "Эксплуатация" },
    entries: [
      { slug: "deployment", title: { en: "Deployment", ru: "Развёртывание" } },
      { slug: "security", title: { en: "Security", ru: "Безопасность" } },
      { slug: "observability", title: { en: "Observability", ru: "Контроль состояния" } },
      { slug: "troubleshooting", title: { en: "Troubleshooting", ru: "Неисправности" } },
      { slug: "cluster", title: { en: "Cluster", ru: "Кластер" } },
      { slug: "federation", title: { en: "Federation", ru: "Федерация" } },
      { slug: "collaboration", title: { en: "Collaboration", ru: "Совместная работа" } },
      {
        slug: "multi-tenant",
        title: { en: "Multi-tenant", ru: "Несколько заказчиков" },
      },
    ],
  },
  {
    id: "ship",
    title: { en: "Ship and hygiene", ru: "Поставка и аккуратность" },
    entries: [
      {
        slug: "solution-developer-guide",
        title: { en: "Solution developer", ru: "Разработчик решений" },
      },
      {
        slug: "external-ide",
        title: { en: "External IDE / ui-pack", ru: "Свой интерфейс (ui-pack)" },
      },
      { slug: "air-gap-deployment", title: { en: "Air-gap", ru: "Закрытый контур" } },
      { slug: "plugins", title: { en: "Plugins", ru: "Плагины" } },
      { slug: "anti-patterns", title: { en: "Common mistakes", ru: "Частые ошибки" } },
      { slug: "known-limitations", title: { en: "Known limitations", ru: "Ограничения" } },
      { slug: "api", title: { en: "HTTP API", ru: "HTTP API" } },
    ],
  },
];

export const DOCS_LIBRARY_HOME_SLUG = "learn";

const TRACK_TO_SECTION: Record<CourseTrack, DocsLibrarySectionId> = {
  start: "overview",
  model: "model",
  compute: "compute",
  screens: "screens",
  marketplace: "marketplace",
  ops: "ops",
  ship: "ship",
};

export function docsSectionForTrack(track: CourseTrack): DocsLibrarySection | undefined {
  const id = TRACK_TO_SECTION[track];
  return DOCS_LIBRARY.find((section) => section.id === id);
}

export function modulePrimaryDocSlug(module: CourseModule): string | null {
  if (module.docs?.[0]) {
    return module.docs[0];
  }
  for (const step of module.steps) {
    if (step.docSlug) {
      return step.docSlug;
    }
  }
  return null;
}

export function entryTitle(entry: DocsLibraryEntry, locale: CourseLocale): string {
  return entry.title[locale];
}

export function sectionTitle(section: DocsLibrarySection, locale: CourseLocale): string {
  return section.title[locale];
}
