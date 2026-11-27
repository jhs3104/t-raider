import { describe, expect, it } from "vitest";
import type { NewsItem } from "../api/types";
import { newsLink, newsSourceText } from "./newsSource";

type Item = Pick<NewsItem, "url" | "sourceType" | "publisher" | "sources">;

const kis: Item = { url: "", sourceType: "KIS_NEWS_KR", publisher: null };

describe("newsSourceText", () => {
  it("names the source type alone when there is no publisher", () => {
    expect(newsSourceText(kis)).toBe("한투 뉴스");
  });

  it("adds the publisher when it differs from the source type name", () => {
    expect(newsSourceText({ ...kis, sourceType: "KIS_NEWS_US", publisher: "연합미국" })).toBe("한투 뉴스 · 연합미국");
  });

  it("does not repeat a publisher that equals the source type name", () => {
    expect(newsSourceText({ url: "", sourceType: "YONHAP_RSS", publisher: "연합뉴스" })).toBe("연합뉴스");
  });

  it("treats a single source like no source list", () => {
    expect(newsSourceText({ ...kis, publisher: "연합미국", sources: [{ sourceType: "KIS_NEWS_KR", publisher: "연합미국", url: "" }] })).toBe(
      "한투 뉴스 · 연합미국",
    );
  });

  it("lists every source of a merged article in the given order", () => {
    expect(
      newsSourceText({
        url: "https://example.com/y",
        sourceType: "YONHAP_RSS",
        publisher: null,
        sources: [
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
        ],
      }),
    ).toBe("연합뉴스 · 한투 뉴스");
  });

  it("shows a source type name once even when two sources share it", () => {
    expect(
      newsSourceText({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y" },
        ],
      }),
    ).toBe("한투 뉴스 · 연합뉴스");
  });

  it("adds the article publisher after the sources when no source name already says it", () => {
    expect(
      newsSourceText({
        ...kis,
        publisher: "연합뉴스",
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: "연합뉴스", url: "" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y" },
        ],
      }),
    ).toBe("한투 뉴스 · 연합뉴스");
    expect(
      newsSourceText({
        ...kis,
        publisher: "이데일리",
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: "이데일리", url: "" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y" },
        ],
      }),
    ).toBe("한투 뉴스 · 연합뉴스 · 이데일리");
  });

  it("shows an unknown source type as it came", () => {
    expect(
      newsSourceText({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "NEW_FEED", publisher: null, url: "" },
        ],
      }),
    ).toBe("한투 뉴스 · NEW_FEED");
  });
});

describe("newsLink", () => {
  it("uses the article url", () => {
    expect(newsLink({ url: "https://example.com/a", sourceType: "YONHAP_RSS", publisher: null })).toEqual({
      href: "https://example.com/a",
      fromOtherSource: null,
    });
  });

  it("has no link when the article url is empty and there are no sources", () => {
    expect(newsLink(kis)).toBeNull();
  });

  it("takes the first source that has a url when the article url is empty", () => {
    expect(
      newsLink({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y1" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y2" },
        ],
      }),
    ).toEqual({ href: "https://example.com/y1", fromOtherSource: "연합뉴스" });
  });

  it("prefers the article url over the sources", () => {
    expect(
      newsLink({
        url: "https://example.com/a",
        sourceType: "YONHAP_RSS",
        publisher: null,
        sources: [
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/a" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "https://example.com/k" },
        ],
      }),
    ).toEqual({ href: "https://example.com/a", fromOtherSource: null });
  });

  it("has no link when no source has a url", () => {
    expect(
      newsLink({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
        ],
      }),
    ).toBeNull();
  });

  it("skips urls that are not http(s)", () => {
    expect(newsLink({ url: "javascript:alert(1)", sourceType: "YONHAP_RSS", publisher: null })).toBeNull();
    expect(
      newsLink({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "javascript:alert(1)" },
          { sourceType: "YONHAP_RSS", publisher: null, url: "https://example.com/y" },
        ],
      }),
    ).toEqual({ href: "https://example.com/y", fromOtherSource: "연합뉴스" });
  });

  it("does not name the source when the fallback link comes from the same source type", () => {
    expect(
      newsLink({
        ...kis,
        sources: [
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
          { sourceType: "KIS_NEWS_KR", publisher: null, url: "https://example.com/k" },
        ],
      }),
    ).toEqual({ href: "https://example.com/k", fromOtherSource: null });
  });
});
