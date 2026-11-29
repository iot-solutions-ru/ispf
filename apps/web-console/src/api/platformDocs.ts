import { request } from "./httpClient";

export type PlatformDocListItem = {
  slug: string;
  locale: string;
  title: string;
};

export type PlatformDocPage = {
  slug: string;
  locale: string;
  path: string;
  title: string;
  markdown: string;
};

export function fetchPlatformDocsCatalog(locale: string): Promise<PlatformDocListItem[]> {
  const q = encodeURIComponent(locale);
  return request(`/api/v1/platform/docs?locale=${q}`);
}

export function fetchPlatformDoc(locale: string, slug: string): Promise<PlatformDocPage> {
  const loc = encodeURIComponent(locale);
  const id = encodeURIComponent(slug);
  return request(`/api/v1/platform/docs/${loc}/${id}`);
}
