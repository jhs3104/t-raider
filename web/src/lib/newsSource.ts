import type { ArticleSource, NewsItem, SourceType } from "../api/types";
import { SOURCE_TYPE_LABEL } from "./labels";

type NewsSourceFields = Pick<NewsItem, "url" | "sourceType" | "publisher" | "sources">;

/** 출처 종류의 표시 이름. 화면이 모르는 종류는 받은 그대로 보인다. */
function sourceTypeName(sourceType: string): string {
  return SOURCE_TYPE_LABEL[sourceType as SourceType] ?? sourceType;
}

/**
 * 기사 한 줄의 출처 표기. 출처 목록이 둘 이상이면(ADR-0025, 같은 기사를 합친 줄) 출처 이름을 받은 순서대로 나란히 쓰고,
 * 아니면 기사 줄의 출처 하나를 쓴다. 같은 이름은 한 번만 쓰고, 발행사가 앞의 이름과 다르면 뒤에 붙인다.
 * 예: "한투 뉴스 · 연합미국", "연합뉴스 · 한투 뉴스".
 */
export function newsSourceText(item: NewsSourceFields): string {
  const types = item.sources && item.sources.length > 1 ? item.sources.map((s) => s.sourceType) : [item.sourceType];
  const names: string[] = [];
  for (const t of types) {
    const name = sourceTypeName(t);
    if (!names.includes(name)) names.push(name);
  }
  if (item.publisher && !names.includes(item.publisher)) names.push(item.publisher);
  return names.join(" · ");
}

export interface NewsLink {
  href: string;
  /** 기사 줄과 다른 출처의 링크를 빌려 왔으면 그 출처 이름. 기사 줄 자신의 링크면 null. */
  fromOtherSource: string | null;
}

/**
 * 원문 링크. 기사 줄의 링크를 먼저 쓰고, 비어 있으면 출처 목록에서 처음으로 링크가 있는 것을 쓴다(ADR-0025).
 * http(s) 주소만 링크로 쓴다. 어느 쪽에도 쓸 링크가 없으면 null("원문 링크 없음").
 */
export function newsLink(item: NewsSourceFields): NewsLink | null {
  const own = safeHttpUrl(item.url);
  if (own) return { href: own, fromOtherSource: null };
  for (const s of item.sources ?? []) {
    const href = safeHttpUrl(s.url);
    if (!href) continue;
    const name = sourceTypeName(s.sourceType);
    return { href, fromOtherSource: name === sourceTypeName(item.sourceType) ? null : name };
  }
  return null;
}

/** http(s) 주소만 돌려준다. 그 밖(javascript: 등)이나 빈 값은 undefined. */
function safeHttpUrl(url: ArticleSource["url"] | null | undefined): string | undefined {
  if (!url) return undefined;
  try {
    const u = new URL(url);
    return u.protocol === "http:" || u.protocol === "https:" ? u.href : undefined;
  } catch {
    return undefined;
  }
}
